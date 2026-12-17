/*
 * Copyright (c) 2026 Jon Brule (KC1ZDJ) <brulejr@gmail.com>
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package io.brulejr.recipe

import io.brulejr.account.Account
import io.brulejr.catalog.CandidateSelection
import io.brulejr.catalog.CatalogService
import io.brulejr.contacts.ContactsService
import io.brulejr.ingest.IngestService
import io.brulejr.ingest.SourceListing
import io.brulejr.plugin.ParameterResult
import io.brulejr.plugin.PluginService
import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.place.Places
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetFile
import io.brulejr.pluginapi.target.TargetPlugin
import org.springframework.transaction.support.TransactionTemplate
import java.io.InputStream
import java.nio.file.Files
import java.time.Clock
import java.time.Instant

/** A user's recipes: saved, checked against the loaded plugins, and previewed against the pool. */
class RecipeService(
    private val repository: RecipeRepository,
    private val edits: CodeplugEditRepository,
    private val files: RecipeFileStore,
    private val pluginService: PluginService,
    private val ingestService: IngestService,
    private val catalogService: CatalogService,
    private val contactsService: ContactsService,
    private val datafill: RecipeDatafill,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {

    fun recipes(viewer: Account): List<Recipe> = repository.recipes(viewer.id!!)

    /**
     * The viewer's recipes as the Recipes list shows them (ADR-0048, amendment for 13a): each target
     * with the required files it lacks and whether it is switched off, a two-line summary of what the
     * recipe selects and how it shapes it, and its sharing, edits and latest run. One query, and no
     * selection from the pool.
     */
    fun listings(viewer: Account): List<RecipeListingView> {
        val labels = targets().associate { it.value to it.label }
        return repository.listings(viewer.id!!).map { listing ->
            val recipe = listing.recipe
            RecipeListingView(
                recipe = recipe,
                targets = recipe.targets.map { target ->
                    RecipeListingTarget(
                        label = labels[target.value] ?: target.value,
                        loaded = labels.containsKey(target.value),
                        on = pluginService.isEnabled(target.targetPluginId),
                        missingFiles = specs(target).filter { it.type is ParameterType.Upload && it.required }
                            .filterNot { "${target.value} ${it.key}" in listing.files }.map { it.label },
                    )
                },
                selects = summary(recipe),
                offTransforms = recipe.spec.transforms.map { it.pluginId }.distinct()
                    .filterNot(pluginService::isEnabled).map { pluginService.descriptor(it)?.name ?: it },
                shareCount = listing.shareCount,
                edited = listing.edited,
                lastRun = listing.lastRun,
            )
        }
    }

    /** Where a recipe selects from and how it shapes it, a line each, from its spec alone. */
    private fun summary(recipe: Recipe): List<String> {
        val selection = recipe.spec.selection
        val where = buildList {
            add(
                when {
                    selection.regions.isNotEmpty() -> selection.regions.joinToString(", ") { Places.shortRegion(it) ?: it }
                    selection.country != null -> selection.country
                    else -> "Everywhere"
                },
            )
            if (selection.sourceIds.isNotEmpty()) add("${selection.sourceIds.size} source${if (selection.sourceIds.size == 1) "" else "s"}")
            if (selection.networks.isNotEmpty()) add(selection.networks.joinToString(", "))
            if (selection.modes.size == 1) add("${selection.modes.single()} only")
            if (!selection.includeSimplex) add("no simplex")
        }
        val contacts = recipe.spec.contacts
        val shape = buildList {
            val steps = recipe.spec.transforms
            add(if (steps.isEmpty()) "No transforms" else steps.joinToString(" → ") { pluginService.descriptor(it.pluginId)?.name ?: it.pluginId })
            if (contacts.enabled) {
                add(
                    "contacts " + (if (contacts.countries.isEmpty()) "everywhere" else contacts.countries.joinToString(", ")) +
                        (contacts.limit?.let { " (max ${"%,d".format(it)})" } ?: ""),
                )
            }
        }
        return listOf(where.joinToString(" · "), shape.joinToString(" · "))
    }

    /** @throws NoSuchElementException if it is not the viewer's */
    fun recipe(viewer: Account, id: Long): Recipe = repository.recipe(viewer.id!!, id) ?: throw NoSuchElementException("no recipe $id")

    /** Every target plugin's device profiles, as the form offers them. */
    fun targets(): List<TargetChoice> = pluginService.targets().flatMap { plugin ->
        val on = pluginService.isEnabled(plugin.descriptor.id)
        plugin.deviceProfiles.map { TargetChoice("${plugin.descriptor.id}/${it.id}", "${plugin.descriptor.name}: ${it.name}", it.name, on) }
    }

    /** The ids of loaded plugins an admin has switched off (ADR-0037): kept where used, never offered. */
    fun offPlugins(): Set<String> = pluginService.descriptors().map { it.id }.filterNot(pluginService::isEnabled).toSet()

    /**
     * The names of the switched-off plugins a generation of [recipe] for [target] would need: the
     * target's, the transforms', and the contact source's when contacts are on. Empty when it can run.
     */
    fun switchedOff(recipe: Recipe, target: RecipeTarget): List<String> {
        val needed = buildList {
            add(target.targetPluginId)
            addAll(recipe.spec.transforms.map { it.pluginId })
            if (recipe.spec.contacts.enabled) add(recipe.spec.contacts.pluginId)
        }
        return needed.distinct().filterNot(pluginService::isEnabled).map { pluginService.descriptor(it)?.name ?: it }
    }

    /** Other users' recipes shared with the viewer, read-only (ADR-0039). */
    fun sharedWithMe(viewer: Account): List<SharedRecipe> = repository.sharedWith(viewer.id!!)

    /** Recipe [id] when someone else shared it with the viewer; null when it is not shared with them. */
    fun shared(viewer: Account, id: Long): SharedRecipe? = repository.shared(viewer.id!!, id)

    /**
     * A recipe the viewer can read: their own or one shared with them (ADR-0039). Everything that
     * changes a recipe or generates from it uses [recipe], which finds only the viewer's own.
     *
     * @throws NoSuchElementException if the recipe is neither
     */
    fun readable(viewer: Account, id: Long): Recipe =
        repository.recipe(viewer.id!!, id) ?: shared(viewer, id)?.recipe ?: throw NoSuchElementException("no recipe $id")

    /** The usernames the viewer's recipe is shared with. */
    fun shares(viewer: Account, id: Long): List<String> = repository.shares(recipe(viewer, id).id)

    /**
     * Shares the viewer's recipe read-only with the user called [username] (ADR-0039). Returns the
     * usernames it is now shared with.
     *
     * @throws IllegalArgumentException when no one, or more than one account, has that username, or it is the viewer
     * @throws NoSuchElementException if the recipe is not the viewer's
     */
    fun share(viewer: Account, id: Long, username: String): List<String> {
        val recipe = recipe(viewer, id)
        val name = username.trim()
        require(name.isNotEmpty()) { "Give the username to share with." }
        val accounts = repository.accountIds(name)
        require(accounts.isNotEmpty()) { "No one called $name has logged in yet." }
        require(accounts.size == 1) { "More than one account is called $name." }
        require(accounts.single() != viewer.id) { "The recipe is already yours." }
        repository.share(recipe.id, accounts.single(), Instant.now(clock))
        return repository.shares(recipe.id)
    }

    /** Stops sharing the viewer's recipe with [username]; returns who it is still shared with. */
    fun unshare(viewer: Account, id: Long, username: String): List<String> {
        val recipe = recipe(viewer, id)
        repository.accountIds(username).forEach { repository.unshare(recipe.id, it) }
        return repository.shares(recipe.id)
    }

    /**
     * Copies a recipe shared with the viewer into their own recipes (ADR-0039). The copy takes the
     * selection, expansion, transforms, contacts, targets and their settings. It leaves out the
     * sources the viewer cannot see and the original's uploaded files, which carry its owner's
     * radio settings. Later changes to either recipe do not reach the other.
     *
     * @throws IllegalArgumentException when the viewer already has the most recipes allowed
     * @throws NoSuchElementException if the recipe is not shared with the viewer
     */
    fun copy(viewer: Account, id: Long): RecipeCopy {
        val original = shared(viewer, id)?.recipe ?: throw NoSuchElementException("no recipe $id shared with you")
        require(repository.count(viewer.id!!) < datafill.maxRecipes) { "You already have ${datafill.maxRecipes} recipes, the most allowed." }
        val visible = sources(viewer).map { it.source.id }.toSet()
        val selection = original.spec.selection
        val kept = selection.sourceIds.filter { it in visible }
        val spec = original.spec.copy(selection = selection.copy(sourceIds = kept))
        val filesLeftOut = repository.files(original.id).map { it.target }.distinct()
        val copyId = transactions.execute {
            val now = Instant.now(clock)
            repository.insert(viewer.id!!, copyName(viewer, original.name), original.targets, spec, now).also { id ->
                // The codeplug's hand edits are part of the recipe (ADR-0045).
                edits.copy(original.id, id, now)
            }
        }!!
        val unseen = selection.sourceIds.size - kept.size
        return RecipeCopy(recipe(viewer, copyId), unseen, filesLeftOut, leftOutNotes(unseen, filesLeftOut))
    }

    /** What a copy left out, as the copy's page and the API list it. */
    fun leftOutNotes(unseenSources: Int, filesLeftOut: List<String>): List<String> {
        val labels = targets().associate { it.value to it.label }
        return buildList {
            if (unseenSources > 0) {
                add("${if (unseenSources == 1) "1 source" else "$unseenSources sources"} of the original that you cannot see.")
            }
            filesLeftOut.forEach { add("The uploaded file for ${labels[it] ?: it}: it holds its owner's radio settings, so upload your own in Target settings.") }
        }
    }

    /** "Name (copy)", then "Name (copy 2)" and on, the first the viewer does not have yet. */
    private fun copyName(viewer: Account, name: String): String =
        generateSequence(1) { it + 1 }.map { n ->
            val suffix = if (n == 1) " (copy)" else " (copy $n)"
            name.take(MAX_NAME - suffix.length).trimEnd() + suffix
        }.first { !repository.nameTaken(viewer.id!!, it, null) }

    /** The sources a recipe can select from: the viewer's own and the shared ones. */
    fun sources(viewer: Account): List<SourceListing> = ingestService.sources(viewer)

    fun create(viewer: Account, form: RecipeForm): RecipeResult {
        val errors = validate(viewer, form, null).toMutableMap()
        if (errors.isEmpty() && repository.count(viewer.id!!) >= datafill.maxRecipes) {
            errors["name"] = "You already have ${datafill.maxRecipes} recipes, the most allowed."
        }
        if (errors.isNotEmpty()) return RecipeResult(null, errors)
        val id = transactions.execute { repository.insert(viewer.id!!, form.name.trim(), targetsOf(form), spec(form, RecipeSpec(transforms = defaultTransforms())), Instant.now(clock)) }!!
        return RecipeResult(recipe(viewer, id), emptyMap())
    }

    fun update(viewer: Account, id: Long, form: RecipeForm): RecipeResult {
        val existing = recipe(viewer, id)
        val errors = validate(viewer, form, id)
        if (errors.isNotEmpty()) return RecipeResult(null, errors)
        val targets = targetsOf(form)
        val kept = targets.map { it.value }.toSet()
        // A target taken off the recipe takes its settings and files with it (ADR-0030).
        val spec = spec(form, existing.spec).let { it.copy(targetSettings = it.targetSettings.filterKeys { target -> target in kept }) }
        val dropped = repository.files(id).filterNot { it.target in kept }
        transactions.executeWithoutResult {
            repository.update(id, form.name.trim(), targets, spec, Instant.now(clock))
            dropped.forEach { repository.deleteFile(id, it.target, it.key) }
            // A radio's codeplug edits go with its target (ADR-0045).
            edits.deleteOtherLayers(id, kept + CodeplugEdits.COMMON)
        }
        dropped.forEach { files.deleteFile(id, it.target, it.key) }
        return RecipeResult(recipe(viewer, id), emptyMap())
    }

    /**
     * Adds, moves or removes one of the recipe's targets and saves it at once (ADR-0048, decision 6), with the rest of
     * the recipe as it is. A removed target's settings, files and codeplug edits go with it, as on [update]. Returns the
     * recipe unchanged with why, when the change is refused (such as removing the last target).
     */
    fun changeSavedTargets(viewer: Account, id: Long, op: String, index: Int?, added: String?): RecipeResult {
        val form = RecipeForm.of(recipe(viewer, id))
        val changed = changeTargets(form, op, index, added)
        if (changed.targets == form.targets) return RecipeResult(recipe(viewer, id), emptyMap())
        return update(viewer, id, changed)
    }

    /** [recipe]'s hand edits to its codeplug in [layer] (ADR-0045); none when it has none. */
    fun codeplugEdits(recipe: Recipe, layer: String): CodeplugEdits = edits.edits(recipe.id, layer)

    /** The layers of [recipe]'s codeplug that hold hand edits: `common` and targets' `plugin/profile` values. */
    fun editedCodeplugLayers(recipe: Recipe): Set<String> = edits.layers(recipe.id)

    /** Keeps [recipe]'s edits in [layer]; the caller has checked the recipe is the viewer's own. */
    fun saveCodeplugEdits(recipe: Recipe, layer: String, layerEdits: CodeplugEdits) =
        edits.save(recipe.id, layer, layerEdits, Instant.now(clock))

    /** Deletes the recipe with its targets' files; its codeplug edits go with it in the database. */
    fun delete(viewer: Account, id: Long) {
        val recipe = recipe(viewer, id)
        repository.delete(recipe.id)
        files.deleteRecipe(recipe.id)
    }

    /** The settings of each of [recipe]'s targets whose plugin has any (ADR-0030), in the recipe's order. */
    fun targetSettings(recipe: Recipe): List<TargetSettingsView> {
        val labels = targets().associate { it.value to it.label }
        val stored = repository.files(recipe.id).groupBy { it.target }
        return recipe.targets.mapNotNull { target ->
            val specs = specs(target)
            if (specs.isEmpty()) return@mapNotNull null
            TargetSettingsView(
                target = target.value,
                label = labels[target.value] ?: target.value,
                values = specs.filterNot { it.type is ParameterType.Upload },
                uploads = specs.filter { it.type is ParameterType.Upload },
                saved = recipe.spec.targetSettings[target.value].orEmpty(),
                files = stored[target.value].orEmpty().associateBy { it.key },
            )
        }
    }

    /** The files kept for [recipe]'s targets. */
    fun files(recipe: Recipe): List<RecipeFile> = repository.files(recipe.id)

    /**
     * Saves [target]'s settings when its plugin accepts them; otherwise returns why not, keyed
     * `params.<key>` as the parameter fields show them.
     *
     * @throws NoSuchElementException if the recipe is not the viewer's or has no such target
     */
    fun saveTargetSettings(viewer: Account, id: Long, target: String, raw: Map<String, String>): Map<String, String> {
        val recipe = recipe(viewer, id)
        val recipeTarget = target(recipe, target)
        val values = settings(raw)
        val result = pluginService.parseParameters(recipeTarget.targetPluginId, values)
        if (result is ParameterResult.Invalid) return result.errors.associate { "params.${it.key}" to it.message }
        val settings = recipe.spec.targetSettings - target + listOfNotNull(values.takeIf { it.isNotEmpty() }?.let { target to it })
        repository.updateSpec(recipe.id, recipe.spec.copy(targetSettings = settings), Instant.now(clock))
        return emptyMap()
    }

    /**
     * Keeps [input] as the file for [target]'s upload parameter [key], replacing the earlier one.
     *
     * @throws NoSuchElementException if the recipe is not the viewer's, or has no such target or upload
     * @throws IllegalArgumentException if the file is empty, too large or of a type the plugin does not accept
     */
    fun uploadTargetFile(
        viewer: Account,
        id: Long,
        target: String,
        key: String,
        filename: String?,
        contentType: String?,
        input: InputStream,
    ): RecipeFile {
        val recipe = recipe(viewer, id)
        val spec = specs(target(recipe, target)).firstOrNull { it.key == key && it.type is ParameterType.Upload }
            ?: throw NoSuchElementException("target $target has no upload $key")
        val name = RecipeFileStore.safe(filename)
        val accept = (spec.type as ParameterType.Upload).accept
        require(accept.isEmpty() || accept.any { name.endsWith(it, ignoreCase = true) }) {
            "${spec.label} must be a ${accept.joinToString(" or ")} file"
        }
        val (path, size) = files.store(recipe.id, target, key, name, input)
        val file = RecipeFile(target, key, name, contentType?.take(255), size, Instant.now(clock))
        repository.saveFile(recipe.id, file, path)
        return file
    }

    /** @throws NoSuchElementException if the recipe is not the viewer's or has no such target */
    fun deleteTargetFile(viewer: Account, id: Long, target: String, key: String) {
        val recipe = recipe(viewer, id)
        target(recipe, target)
        repository.deleteFile(recipe.id, target, key)
        files.deleteFile(recipe.id, target, key)
    }

    /**
     * What [target]'s plugin is given when it writes: its checked settings and its files.
     *
     * @throws IllegalStateException naming the bad setting or the missing file
     */
    fun targetInput(recipe: Recipe, target: RecipeTarget): TargetInput {
        val specs = specs(target)
        val label = targets().firstOrNull { it.value == target.value }?.label ?: target.value
        val params = when (val result = pluginService.parseParameters(target.targetPluginId, recipe.spec.targetSettings[target.value].orEmpty())) {
            is ParameterResult.Valid -> result.values
            is ParameterResult.Invalid ->
                throw IllegalStateException("the settings of $label are not valid (${result.errors.joinToString("; ") { "${it.key} ${it.message}" }})")
        }
        val stored = repository.files(recipe.id).filter { it.target == target.value }.associateBy { it.key }
        val available = specs.filter { it.type is ParameterType.Upload }.mapNotNull { spec ->
            val file = stored[spec.key]
            val path = file?.let { repository.filePath(recipe.id, target.value, spec.key) }?.let(files::resolve)
            if (file == null || path == null) {
                check(!spec.required) { "$label needs its ${spec.label} uploaded on the recipe page" }
                return@mapNotNull null
            }
            spec.key to object : TargetFile {
                override val filename = file.filename
                override val contentType = file.contentType
                override val size = file.size
                override fun open(): InputStream = Files.newInputStream(path)
            }
        }.toMap()
        return TargetInput(params, available)
    }

    /** What [recipe] selects from the viewer's pool now. */
    fun preview(viewer: Account, recipe: Recipe): RecipePreview {
        val selection = select(viewer, recipe)
        return RecipePreview(
            repeaters = selection.candidates.repeaters.size,
            simplex = selection.candidates.simplex.size,
            talkgroups = selection.candidates.talkgroups.size,
            leftOut = selection.report.map { "${it.subject}: ${it.detail}" },
            contacts = contactsPreview(recipe),
            targets = targetPreviews(recipe),
        )
    }

    /** Each of the recipe's targets, with its name and, with contacts on, its radio's contact cap. */
    fun targetPreviews(recipe: Recipe): List<RecipeTargetPreview> {
        val labels = targets().associate { it.value to it.label }
        val contacts = recipe.spec.contacts
        return recipe.targets.map { target ->
            val deviceMax = runCatching { resolve(target).second.limits.maxContacts }.getOrNull()
            RecipeTargetPreview(
                value = target.value,
                label = labels[target.value] ?: target.value,
                loaded = labels.containsKey(target.value),
                on = pluginService.isEnabled(target.targetPluginId),
                contactCap = if (contacts.enabled) contacts.cap(deviceMax) else null,
                contactsCappedByDevice = contacts.enabled && contacts.cappedByDevice(deviceMax),
            )
        }
    }

    /**
     * The form with its target list changed, for the form's add, remove and move buttons;
     * nothing is saved. [op] is `add` (of [added]), `remove`, `up` or `down` (of [index]).
     */
    fun changeTargets(form: RecipeForm, op: String, index: Int?, added: String?): RecipeForm {
        val targets = form.targets.toMutableList()
        when (op) {
            "add" -> if (added != null && added !in targets && targets.size < MAX_TARGETS && targets().any { it.value == added && it.on }) targets += added
            "remove" -> if (index != null && index in targets.indices) targets.removeAt(index)
            "up" -> if (index != null && index in 1..targets.lastIndex) targets.add(index - 1, targets.removeAt(index))
            "down" -> if (index != null && index in 0 until targets.lastIndex) targets.add(index + 1, targets.removeAt(index))
        }
        return form.copy(targets = targets)
    }

    /** What the recipe's contacts section will do; null when it is off. */
    /** The configured starting chain, without transforms that are not loaded. */
    private fun defaultTransforms(): List<TransformStep> {
        val loaded = pluginService.transforms().map { it.descriptor.id }.toSet()
        return datafill.defaultTransforms.filter { it in loaded }.distinct().map { TransformStep(it) }
    }

    /** The transforms that can be added to a recipe, by name. */
    fun transformChoices(): List<PluginDescriptor> = pluginService.transforms().map { it.descriptor }.sortedBy { it.name }

    /**
     * Replaces the recipe's whole transform chain (the REST API). Every step must name a loaded transform and
     * have valid parameters; errors are keyed `transforms[i].pluginId` or `transforms[i].params.<key>`.
     */
    fun saveTransforms(viewer: Account, id: Long, steps: List<TransformStep>): RecipeResult {
        val recipe = recipe(viewer, id)
        val cleaned = steps.map { it.copy(params = settings(it.params)) }
        val errors = buildMap {
            if (cleaned.size > MAX_TRANSFORMS) put("transforms", "Use at most $MAX_TRANSFORMS transforms.")
            cleaned.forEachIndexed { index, step -> stepErrors(step).forEach { (key, message) -> put("transforms[$index].$key", message) } }
            val had = recipe.spec.transforms.map { it.pluginId }.toSet()
            cleaned.forEachIndexed { index, step ->
                if (step.pluginId !in had && !pluginService.isEnabled(step.pluginId)) put("transforms[$index].pluginId", "is switched off by an admin.")
            }
        }
        if (errors.isNotEmpty()) return RecipeResult(null, errors)
        storeTransforms(recipe, cleaned)
        return RecipeResult(recipe(viewer, id), emptyMap())
    }

    /**
     * Adds a transform with its defaults to the end of the chain, or removes or moves the step at [index]; saved
     * at once, as none of these can make the chain invalid.
     */
    fun changeTransforms(viewer: Account, id: Long, op: String, index: Int?, added: String?): Recipe {
        val recipe = recipe(viewer, id)
        val steps = recipe.spec.transforms.toMutableList()
        when (op) {
            "add" -> if (added != null && steps.size < MAX_TRANSFORMS && pluginService.transforms().any { it.descriptor.id == added } && pluginService.isEnabled(added)) {
                steps += TransformStep(added)
            }
            "remove" -> if (index != null && index in steps.indices) steps.removeAt(index)
            "up" -> if (index != null && index in 1..steps.lastIndex) steps.add(index - 1, steps.removeAt(index))
            "down" -> if (index != null && index in 0 until steps.lastIndex) steps.add(index + 1, steps.removeAt(index))
        }
        if (steps != recipe.spec.transforms) storeTransforms(recipe, steps)
        return recipe(viewer, id)
    }

    /** Saves the parameters of the step at [index] if they are valid; errors are keyed `params.<key>`. */
    fun updateTransform(viewer: Account, id: Long, index: Int, raw: Map<String, String>): Map<String, String> {
        val recipe = recipe(viewer, id)
        val step = recipe.spec.transforms.getOrNull(index) ?: throw NoSuchElementException("recipe $id has no transform $index")
        val updated = step.copy(params = settings(raw))
        val errors = stepErrors(updated)
        if (errors.isEmpty()) storeTransforms(recipe, recipe.spec.transforms.toMutableList().also { it[index] = updated })
        return errors
    }

    private fun stepErrors(step: TransformStep): Map<String, String> {
        if (pluginService.transforms().none { it.descriptor.id == step.pluginId }) return mapOf("pluginId" to "is not a loaded transform.")
        return when (val result = pluginService.parseParameters(step.pluginId, step.params)) {
            is ParameterResult.Valid -> emptyMap()
            is ParameterResult.Invalid -> result.errors.associate { "params.${it.key}" to it.message }
        }
    }

    private fun storeTransforms(recipe: Recipe, steps: List<TransformStep>) =
        repository.updateSpec(recipe.id, recipe.spec.copy(transforms = steps), Instant.now(clock))

    /** What is stored: the values given, trimmed, without the empty ones (which mean "the default"). */
    private fun settings(raw: Map<String, String>): Map<String, String> =
        raw.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }.toSortedMap()

    private fun contactsPreview(recipe: Recipe): RecipeContactsPreview? {
        val contacts = recipe.spec.contacts
        if (!contacts.enabled) return null
        return RecipeContactsPreview(
            countries = contacts.countries,
            regions = contacts.regions,
            cache = contactsService.status().firstOrNull { it.pluginId == contacts.pluginId },
        )
    }

    fun select(viewer: Account, recipe: Recipe): CandidateSelection = catalogService.candidates(viewer.id!!, recipe.spec.selection.query())

    /** The target plugin and device profile [target] names; an error naming what is no longer loaded otherwise. */
    fun resolve(target: RecipeTarget): Pair<TargetPlugin, DeviceProfile> {
        val plugin = pluginService.targets().firstOrNull { it.descriptor.id == target.targetPluginId }
            ?: throw IllegalStateException("the target ${target.targetPluginId} is not loaded")
        val profile = plugin.deviceProfiles.firstOrNull { it.id == target.deviceProfileId }
            ?: throw IllegalStateException("${plugin.descriptor.name} has no device profile ${target.deviceProfileId}")
        return plugin to profile
    }

    fun count(): Long = repository.count()

    fun datafill(): RecipeDatafill = datafill

    private fun validate(viewer: Account, form: RecipeForm, id: Long?): Map<String, String> = buildMap {
        val name = form.name.trim()
        when {
            name.isEmpty() -> put("name", "Give the recipe a name.")
            name.length > MAX_NAME -> put("name", "Use at most $MAX_NAME characters.")
            repository.nameTaken(viewer.id!!, name, id) -> put("name", "You already have a recipe with this name.")
        }
        val known = targets().map { it.value }.toSet()
        val off = targets().filterNot { it.on }.map { it.value }.toSet()
        val kept = id?.let { repository.recipe(viewer.id!!, it) }?.targets?.map { it.value }.orEmpty().toSet()
        when {
            form.targets.isEmpty() -> put("targets", "Add at least one target.")
            form.targets.any { it !in known } -> put("targets", "Choose only targets from the list.")
            form.targets.any { it in off && it !in kept } -> put("targets", "A target you added is switched off by an admin.")
            form.targets.size != form.targets.distinct().size -> put("targets", "Add each target only once.")
            form.targets.size > MAX_TARGETS -> put("targets", "Use at most $MAX_TARGETS targets.")
        }
        val visible = sources(viewer).map { it.source.id }.toSet()
        if (!visible.containsAll(form.sourceIds)) put("sourceIds", "Choose only sources you can see.")
        if (!form.country.isNullOrBlank() && !Places.isCountryCode(form.country)) put("country", "Give a country code or name, such as US or United States.")
        if (form.regionList().any { it.length > MAX_PLACE }) put("regions", "Each region can have at most $MAX_PLACE characters.")
        if (form.networkList().any { it.length > MAX_PLACE }) put("networks", "Each network can have at most $MAX_PLACE characters.")
        if (form.modes.any { it !in RecipeForm.MODES }) put("modes", "Choose DMR, FM or both.")
        if (!form.power.isNullOrBlank() && RecipeSpec.POWERS.none { it.name == form.power }) put("power", "Choose high, medium or low.")
        if (!form.bandwidth.isNullOrBlank() && Bandwidth.entries.none { it.name == form.bandwidth }) put("bandwidth", "Choose wide or narrow.")
        if (form.contactsEnabled && pluginService.contactSources().isEmpty()) put("contactsEnabled", "No contact source is loaded.")
        form.contactCountryList().firstOrNull { !Places.isCountryCode(it) }?.let { put("contactCountries", "$it is not a country RadioID knows; give a code or name, such as US or United States.") }
        if (form.contactRegionList().any { it.length > MAX_PLACE }) put("contactRegions", "Each region can have at most $MAX_PLACE characters.")
        if (!form.contactLimit.isNullOrBlank() && contactLimit(form) == null) {
            put("contactLimit", "Give a whole number from 1 to ${"%,d".format(MAX_CONTACT_LIMIT)}, or leave it empty.")
        }
    }

    /** The form's selection; the expansion options and transforms of [previous] are kept. */
    private fun spec(form: RecipeForm, previous: RecipeSpec?) = (previous ?: RecipeSpec()).copy(
        selection = RecipeSelection(
            sourceIds = form.sourceIds.distinct().sorted(),
            includeManual = form.includeManual,
            country = Places.country(form.country),
            regions = form.regionList().map { Places.region(it, form.country)!! }.distinct(),
            includeSimplex = form.includeSimplex,
            networks = form.networkList().mapNotNull { Places.network(it) }.distinctBy { it.lowercase() },
            // Both modes, or none ticked, mean no filter.
            modes = form.modes.distinct().filter { it in RecipeForm.MODES }.sorted().takeIf { it.size == 1 }.orEmpty(),
        ),
        expansion = (previous ?: RecipeSpec()).expansion - RecipeSpec.POWER - RecipeSpec.BANDWIDTH +
            listOfNotNull(
                form.power?.takeIf { it.isNotBlank() }?.let { RecipeSpec.POWER to it },
                form.bandwidth?.takeIf { it.isNotBlank() }?.let { RecipeSpec.BANDWIDTH to it },
            ),
        contacts = RecipeContacts(
            enabled = form.contactsEnabled,
            pluginId = previous?.contacts?.pluginId?.takeIf { id -> pluginService.contactSources().any { it.descriptor.id == id } }
                ?: pluginService.contactSources().firstOrNull()?.descriptor?.id
                ?: RecipeContacts.DEFAULT_PLUGIN,
            countries = form.contactCountryList().map { Places.country(it)!! }.distinct(),
            regions = form.contactRegionList().map { Places.region(it, form.contactCountryList().singleOrNull())!! }.distinct(),
            limit = contactLimit(form),
        ),
    )

    private fun contactLimit(form: RecipeForm): Int? =
        form.contactLimit?.trim()?.replace(",", "")?.toIntOrNull()?.takeIf { it in 1..MAX_CONTACT_LIMIT }

    private fun target(recipe: Recipe, target: String): RecipeTarget =
        recipe.targets.firstOrNull { it.value == target } ?: throw NoSuchElementException("recipe ${recipe.id} has no target $target")

    private fun specs(target: RecipeTarget): List<ParameterSpec> = pluginService.descriptor(target.targetPluginId)?.parameters.orEmpty()

    private fun targetsOf(form: RecipeForm): List<RecipeTarget> = form.targets.map { RecipeTarget.parse(it)!! }

    private companion object {
        const val MAX_TARGETS = 10
        const val MAX_TRANSFORMS = 20
        const val MAX_NAME = 100
        const val MAX_PLACE = 100
        const val MAX_CONTACT_LIMIT = 1_000_000
    }
}
