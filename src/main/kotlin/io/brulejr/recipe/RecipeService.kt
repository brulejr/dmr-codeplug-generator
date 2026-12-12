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
import io.brulejr.plugin.PluginService
import io.brulejr.pluginapi.place.Places
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetPlugin
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/** A user's recipes: saved, checked against the loaded plugins, and previewed against the pool. */
class RecipeService(
    private val repository: RecipeRepository,
    private val pluginService: PluginService,
    private val ingestService: IngestService,
    private val catalogService: CatalogService,
    private val contactsService: ContactsService,
    private val datafill: RecipeDatafill,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {

    fun recipes(viewer: Account): List<Recipe> = repository.recipes(viewer.id!!)

    /** @throws NoSuchElementException if it is not the viewer's */
    fun recipe(viewer: Account, id: Long): Recipe = repository.recipe(viewer.id!!, id) ?: throw NoSuchElementException("no recipe $id")

    /** Every target plugin's device profiles, as the form offers them. */
    fun targets(): List<TargetChoice> = pluginService.targets().flatMap { plugin ->
        plugin.deviceProfiles.map { TargetChoice("${plugin.descriptor.id}/${it.id}", "${plugin.descriptor.name}: ${it.name}", it.name) }
    }

    /** The sources a recipe can select from: the viewer's own and the shared ones. */
    fun sources(viewer: Account): List<SourceListing> = ingestService.sources(viewer)

    fun create(viewer: Account, form: RecipeForm): RecipeResult {
        val errors = validate(viewer, form, null).toMutableMap()
        if (errors.isEmpty() && repository.count(viewer.id!!) >= datafill.maxRecipes) {
            errors["name"] = "You already have ${datafill.maxRecipes} recipes, the most allowed."
        }
        if (errors.isNotEmpty()) return RecipeResult(null, errors)
        val id = transactions.execute { repository.insert(viewer.id!!, form.name.trim(), targetsOf(form), spec(form, null), Instant.now(clock)) }!!
        return RecipeResult(recipe(viewer, id), emptyMap())
    }

    fun update(viewer: Account, id: Long, form: RecipeForm): RecipeResult {
        val existing = recipe(viewer, id)
        val errors = validate(viewer, form, id)
        if (errors.isNotEmpty()) return RecipeResult(null, errors)
        transactions.executeWithoutResult { repository.update(id, form.name.trim(), targetsOf(form), spec(form, existing.spec), Instant.now(clock)) }
        return RecipeResult(recipe(viewer, id), emptyMap())
    }

    fun delete(viewer: Account, id: Long) = repository.delete(recipe(viewer, id).id)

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
            "add" -> if (added != null && added !in targets && targets.size < MAX_TARGETS && targets().any { it.value == added }) targets += added
            "remove" -> if (index != null && index in targets.indices) targets.removeAt(index)
            "up" -> if (index != null && index in 1..targets.lastIndex) targets.add(index - 1, targets.removeAt(index))
            "down" -> if (index != null && index in 0 until targets.lastIndex) targets.add(index + 1, targets.removeAt(index))
        }
        return form.copy(targets = targets)
    }

    /** What the recipe's contacts section will do; null when it is off. */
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
        when {
            form.targets.isEmpty() -> put("targets", "Add at least one target.")
            form.targets.any { it !in known } -> put("targets", "Choose only targets from the list.")
            form.targets.size != form.targets.distinct().size -> put("targets", "Add each target only once.")
            form.targets.size > MAX_TARGETS -> put("targets", "Use at most $MAX_TARGETS targets.")
        }
        val visible = sources(viewer).map { it.source.id }.toSet()
        if (!visible.containsAll(form.sourceIds)) put("sourceIds", "Choose only sources you can see.")
        if (!form.country.isNullOrBlank() && !Places.isCountryCode(form.country)) put("country", "Give a country code or name, such as US or United States.")
        if (form.regionList().any { it.length > MAX_PLACE }) put("regions", "Each region can have at most $MAX_PLACE characters.")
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

    private fun targetsOf(form: RecipeForm): List<RecipeTarget> = form.targets.map { RecipeTarget.parse(it)!! }

    private companion object {
        const val MAX_TARGETS = 10
        const val MAX_NAME = 100
        const val MAX_PLACE = 100
        const val MAX_CONTACT_LIMIT = 1_000_000
    }
}
