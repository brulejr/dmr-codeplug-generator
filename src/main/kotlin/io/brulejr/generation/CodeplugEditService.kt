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

package io.brulejr.generation

import io.brulejr.account.Account
import io.brulejr.catalog.CatalogService
import io.brulejr.recipe.AddedChannel
import io.brulejr.pluginapi.candidate.Candidate
import io.brulejr.pluginapi.candidate.CandidateRepeater
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.place.Places
import io.brulejr.pluginapi.radio.Bands
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.target.DeviceFeature
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.recipe.LayoutScanList
import io.brulejr.recipe.LayoutZone
import io.brulejr.recipe.Recipe
import io.brulejr.recipe.RecipeService

/**
 * A recipe's hand edits to its codeplug (ADR-0045): read by whoever can read the recipe, changed
 * only by its owner. Values are checked when saved; the edits are replayed by [CodeplugBuilder].
 * The layers are `common`, replayed after the transforms, and one per target of the recipe, by its
 * `plugin/profile` value, replayed after that radio's fit; a radio's edits are also checked against
 * its device profile ([RadioLimitCheck]).
 */
class CodeplugEditService(
    private val recipeService: RecipeService,
    private val builder: CodeplugBuilder,
    private val catalogService: CatalogService,
) {

    /**
     * The layer's edits, with those whose channel the codeplug built from the viewer's pool lacks.
     *
     * @throws NoSuchElementException if the viewer can neither own nor read the recipe, or it has no such layer
     * @throws GenerationRefusedException when the codeplug cannot be built
     */
    fun edits(viewer: Account, recipeId: Long, layer: String): CodeplugEditsView {
        val recipe = recipeService.readable(viewer, recipeId)
        checkLayer(recipe, layer)
        val edits = recipeService.codeplugEdits(recipe, layer)
        if (edits.isEmpty()) return CodeplugEditsView.of(layer, edits, emptyList())
        val present = base(layer, layered(viewer, recipe, layer, edits).input, edits).channels.map { it.id }.toSet()
        return CodeplugEditsView.of(layer, edits, edits.channelIds().filterNot { it in present }.sorted())
    }

    /**
     * Sets [fields] of channel [channelId], each checked; a null value clears a field that can be cleared.
     *
     * @throws CodeplugEditException naming each field refused; nothing is saved then
     * @throws NoSuchElementException if the recipe is not the viewer's, or has no such layer
     */
    fun setFields(viewer: Account, recipeId: Long, layer: String, channelId: String, fields: Map<String, String?>): CodeplugEditsView {
        val recipe = owned(viewer, recipeId, layer, channelId)
        if (fields.isEmpty()) throw CodeplugEditException(mapOf("fields" to "are required: one or more of ${CHANNEL_EDITABLE.joinToString()}"))
        recipeService.codeplugEdits(recipe, layer).added(channelId)?.let { added ->
            if ("kind" in fields) throw CodeplugEditException(mapOf("kind" to "cannot change: remove the channel and add it again"))
            val cleared = fields.filter { (field, value) -> value == null && field in CHANNEL_EDITABLE && field !in CHANNEL_CLEARABLE }
            if (cleared.isNotEmpty()) throw CodeplugEditException(cleared.mapValues { "cannot be cleared" })
            val checked = checkAdded(viewer, added.fields - "talkgroupName" + fields)
            return save(viewer, recipe, layer) { it.withAdded(added.copy(fields = checked)) }
        }
        val checked = fields.mapValues { (field, value) -> checkChannelField(field, value) }
        val errors = checked.filterValues { it.isFailure }.mapValues { it.value.exceptionOrNull()!!.message!! }
        if (errors.isNotEmpty()) throw CodeplugEditException(errors)
        val values = checked.mapValues { (_, value) -> value.getOrNull() }
        val edits = recipeService.codeplugEdits(recipe, layer)
        if (edits.scanLists == null || CodeplugEdits.SCAN_LIST !in values) return save(viewer, recipe, layer) { it.withFields(channelId, values) }
        // With a scan list layout, the channel moves in it: out of its first list into the one named (ADR-0050, decision 8).
        val layout = scanLayout(layer, layered(viewer, recipe, layer, edits).input, edits)
        val moved = layout.channelMoved(channelId, layout.listOf(channelId), values[CodeplugEdits.SCAN_LIST])
        val rest = values - CodeplugEdits.SCAN_LIST
        return saveScanLayout(viewer, recipe, layer, moved) { if (rest.isEmpty()) it else it.withFields(channelId, rest) }
    }

    /**
     * Removes the edit to [field] of channel [channelId], so the transformed value shows again.
     *
     * @throws CodeplugEditException if [field] is not one an edit can set
     * @throws NoSuchElementException if the recipe is not the viewer's, or has no such layer
     */
    fun undo(viewer: Account, recipeId: Long, layer: String, channelId: String, field: String): CodeplugEditsView {
        val recipe = owned(viewer, recipeId, layer, channelId)
        if (field !in CHANNEL_EDITABLE) throw CodeplugEditException(mapOf(field to "is not a channel field an edit can set"))
        if (recipeService.codeplugEdits(recipe, layer).added(channelId) != null) {
            throw CodeplugEditException(mapOf(field to "is an added channel's own value, with nothing to go back to"))
        }
        return save(viewer, recipe, layer) { it.withoutField(channelId, field) }
    }

    /** Hides channel [channelId] in this layer, or shows it again. */
    fun setHidden(viewer: Account, recipeId: Long, layer: String, channelId: String, hidden: Boolean): CodeplugEditsView {
        val recipe = owned(viewer, recipeId, layer, channelId)
        return save(viewer, recipe, layer) { it.withHidden(channelId, hidden) }
    }

    /**
     * Sets the layer's whole zone layout: [zones] with their channels in order, and the [unzoned]
     * channels. Names are trimmed; channels the codeplug lacks are kept, and leave the layout silently.
     *
     * @throws CodeplugEditException naming what is refused; nothing is saved then
     * @throws NoSuchElementException if the recipe is not the viewer's, or has no such layer
     */
    fun setLayout(viewer: Account, recipeId: Long, layer: String, zones: List<LayoutZone>, unzoned: List<String>): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        val trimmed = zones.map { it.copy(id = it.id.trim(), name = it.name.trim().replace(Regex("\\s+"), " ")) }
        val errors = checkLayout(trimmed, unzoned)
        if (errors.isNotEmpty()) throw CodeplugEditException(errors)
        return save(viewer, recipe, layer) { it.withLayout(trimmed, unzoned.distinct()) }
    }

    /** Drops the layer's zone layout, so the transforms' zones show again. */
    fun undoLayout(viewer: Account, recipeId: Long, layer: String): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        return save(viewer, recipe, layer) { it.withLayout(null) }
    }

    /**
     * Changes the layer's zone layout as the editor does: [change] gets the layout as it applies now
     * (the transforms' zones before the first change) and the transforms' zones, and returns the
     * layout to save.
     *
     * @throws CodeplugEditException if [change] or the layout it makes is refused; nothing is saved then
     * @throws NoSuchElementException if the recipe is not the viewer's, or has no such layer
     * @throws GenerationRefusedException when the codeplug cannot be built
     */
    fun changeLayout(viewer: Account, recipeId: Long, layer: String, change: (ZoneLayout, ZoneLayout) -> ZoneLayout): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        val edits = recipeService.codeplugEdits(recipe, layer)
        val input = layered(viewer, recipe, layer, edits).input
        val next = change(CodeplugEditor.layout(base(layer, input, edits), edits), start(layer, input, edits))
        return setLayout(viewer, recipeId, layer, next.zones, next.unzoned)
    }

    /**
     * Sets the layer's whole scan list layout (ADR-0050): [lists] with their channels in order, and the [unscanned]
     * channels. It takes over the channels' scan list edits. Names are trimmed; channels the codeplug lacks are kept,
     * and leave the layout silently.
     *
     * @throws CodeplugEditException naming what is refused, or for a radio without scan lists; nothing is saved then
     * @throws NoSuchElementException if the recipe is not the viewer's, or has no such layer
     */
    fun setScanLayout(viewer: Account, recipeId: Long, layer: String, lists: List<LayoutScanList>, unscanned: List<String>): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        return saveScanLayout(viewer, recipe, layer, ScanListLayout(lists, unscanned))
    }

    /** Drops the layer's scan list layout, so the transforms' scan lists show again. */
    fun undoScanLayout(viewer: Account, recipeId: Long, layer: String): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        return save(viewer, recipe, layer) { it.withScanLayout(null) }
    }

    /**
     * Changes the layer's scan list layout as the editor does: [change] gets the layout as it applies now (the
     * transforms' lists and the channels' scan list edits before the first change), and returns the layout to save.
     *
     * @throws CodeplugEditException if [change] or the layout it makes is refused; nothing is saved then
     * @throws NoSuchElementException if the recipe is not the viewer's, or has no such layer
     * @throws GenerationRefusedException when the codeplug cannot be built
     */
    fun changeScanLayout(viewer: Account, recipeId: Long, layer: String, change: (ScanListLayout) -> ScanListLayout): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        val edits = recipeService.codeplugEdits(recipe, layer)
        return saveScanLayout(viewer, recipe, layer, change(scanLayout(layer, layered(viewer, recipe, layer, edits).input, edits)))
    }

    /** Checks and saves [layout] as the layer's scan list layout, with [also] changing the edits too. */
    private fun saveScanLayout(
        viewer: Account,
        recipe: Recipe,
        layer: String,
        layout: ScanListLayout,
        also: (CodeplugEdits) -> CodeplugEdits = { it },
    ): CodeplugEditsView {
        if (layerProfile(recipe, layer)?.let(::hasScanLists) == false) {
            throw CodeplugEditException(mapOf("scanLists" to "are not something this radio has, so it has no scan list layout"))
        }
        val trimmed = layout.lists.map { it.copy(id = it.id.trim(), name = it.name.trim().replace(Regex("\\s+"), " ")) }
        val errors = checkScanLayout(trimmed, layout.unscanned)
        if (errors.isNotEmpty()) throw CodeplugEditException(errors)
        return save(viewer, recipe, layer) { also(it.withScanLayout(trimmed, layout.unscanned.distinct())) }
    }

    /**
     * Adds a channel that exists only in this recipe: [input] holds an added channel's fields (see
     * [AddedChannel]), checked as the pool checks a hand-added record; a DMR one's talkgroup must be
     * one the viewer can see. It goes last in zone [zoneId] of the layer's zones as they apply now,
     * or in no zone for null.
     *
     * @return the edits, and the new channel's id
     * @throws CodeplugEditException naming each field refused; nothing is saved then
     * @throws NoSuchElementException if the recipe is not the viewer's, or has no such layer
     * @throws GenerationRefusedException when the codeplug cannot be built
     */
    fun add(viewer: Account, recipeId: Long, layer: String, input: Map<String, String?>, zoneId: String?): Pair<CodeplugEditsView, String> {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        val edits = recipeService.codeplugEdits(recipe, layer)
        if (edits.added.size >= EDIT_MAX_ADDED) throw CodeplugEditException(mapOf("channels" to "are at most $EDIT_MAX_ADDED added by hand"))
        val checked = checkAdded(viewer, input)
        val layered = layered(viewer, recipe, layer, edits)
        val layout = CodeplugEditor.layout(base(layer, layered.input, edits), edits)
        if (zoneId != null && layout.zones.none { it.id == zoneId }) throw CodeplugEditException(mapOf("zone" to "is not one of the zones"))
        val channel = AddedChannel(edits.nextAddedId(layer), zoneId, checked)
        var next = edits.withAdded(channel)
        if (edits.zones != null) {
            next = if (zoneId == null) next.withLayout(edits.zones, edits.unzoned + channel.id)
            else next.withLayout(edits.zones!!.map { if (it.id == zoneId) it.copy(channelIds = it.channelIds + channel.id) else it }, edits.unzoned)
        }
        val lists = edits.scanLists
        if (lists != null) {
            // The layout places it: in the list its scan list names, or a new one, or in none.
            val placed = ScanListLayout(lists, edits.unscanned + channel.id).channelMoved(channel.id, null, checked[CodeplugEdits.SCAN_LIST])
            next = next.withScanLayout(placed.lists, placed.unscanned)
        }
        checkRadio(layered, layer, edits, next)
        recipeService.saveCodeplugEdits(recipe, layer, next)
        return CodeplugEditsView.of(layer, next) to channel.id
    }

    /**
     * Removes the added channel [channelId] from the layer, its zone and its edits with it.
     *
     * @throws NoSuchElementException if the recipe is not the viewer's, or has no such layer or added channel
     */
    fun removeAdded(viewer: Account, recipeId: Long, layer: String, channelId: String): CodeplugEditsView {
        val recipe = owned(viewer, recipeId, layer, channelId)
        if (recipeService.codeplugEdits(recipe, layer).added(channelId) == null) throw NoSuchElementException("no added channel $channelId")
        return save(viewer, recipe, layer) { it.withoutAdded(channelId) }
    }

    /** [input] checked as an added channel's fields, with its talkgroup's name for a DMR one. */
    private fun checkAdded(viewer: Account, input: Map<String, String?>): Map<String, String?> {
        val checked = checkAddedChannel(input).getOrElse { throw it }
        if (checked["kind"] != AddedChannel.DMR) return checked
        val talkgroup = catalogService.visibleTalkgroup(viewer.id!!, checked.getValue("network")!!, checked.getValue("talkgroup")!!.toInt())
            ?: throw CodeplugEditException(mapOf("talkgroup" to "is not a talkgroup of ${checked["network"]} in your pool"))
        return checked + mapOf("network" to talkgroup.network, "talkgroupName" to talkgroup.name)
    }

    /** The codeplug the layer's edits apply to: [transformed] with the layer's added channels. */
    private fun base(layer: String, transformed: CodeplugIR, edits: CodeplugEdits): CodeplugIR =
        CodeplugEditor(CodeplugEditor.stage(layer)).base(transformed, edits)

    /** The scan lists as the layer's edits give them to [transformed], hidden channels included (ADR-0050). */
    private fun scanLayout(layer: String, transformed: CodeplugIR, edits: CodeplugEdits): ScanListLayout =
        CodeplugEditor(CodeplugEditor.stage(layer)).scanLayout(transformed, edits)

    /** The zones before any zone edit: the transforms', with the added channels in the zones they were added to. */
    private fun start(layer: String, transformed: CodeplugIR, edits: CodeplugEdits): ZoneLayout =
        CodeplugEditor.layout(base(layer, transformed, edits.withLayout(null)), CodeplugEdits())

    /**
     * The layer as the editor shows it: every channel the transforms made, with the layer's edits
     * laid over it, hidden ones included (ADR-0045).
     *
     * @throws NoSuchElementException if the viewer can neither own nor read the recipe, or it has no such layer
     * @throws GenerationRefusedException when the codeplug cannot be built
     */
    fun editor(viewer: Account, recipeId: Long, layer: String): CodeplugEditorView {
        val recipe = recipeService.readable(viewer, recipeId)
        checkLayer(recipe, layer)
        val edits = recipeService.codeplugEdits(recipe, layer)
        val layered = layered(viewer, recipe, layer, edits)
        val transformed = base(layer, layered.input, edits)
        val layout = CodeplugEditor.layout(transformed, edits)
        val edited = PreviewChannel.of(layered.output).associateBy { it.id }
        val zoneNames = layout.zones.associate { it.id to it.name }
        val sources = transformed.channels.associate { it.id to it.provenance?.candidateId }
        val repeaters = sources.mapValues { (_, id) -> id?.let(layered.candidate) as? CandidateRepeater }
        val bands = transformed.channels.associate { it.id to Bands.of(it.rxHz) }
        val order = layout.order().withIndex().associate { (i, id) -> id to i }
        val rows = PreviewChannel.of(transformed).sortedBy { order[it.id] ?: Int.MAX_VALUE }.map { original ->
            val zoneId = layout.zoneOf(original.id)
            EditorRow(
                channel = edited[original.id] ?: original,
                zoneId = zoneId,
                zone = zoneId?.let { zoneNames[it] },
                hidden = original.id in edits.hidden,
                edited = edits.channels[original.id]?.keys.orEmpty(),
                poolPath = poolPath(sources[original.id]),
                added = edits.added(original.id) != null,
                settings = edits.settings[original.id].orEmpty().filterValues { it != null }.mapValues { it.value!! },
                effective = layered.settings.raw(original.id),
                region = repeaters[original.id]?.region?.let(Places::shortRegion),
                callsign = repeaters[original.id]?.callsign,
                city = repeaters[original.id]?.city,
                band = bands[original.id].orEmpty(),
            )
        }
        val present = transformed.channels.map { it.id }.toSet()
        val profile = layered.profile
        return CodeplugEditorView(
            recipe = recipe,
            layer = layer,
            owned = recipe.ownerId == viewer.id,
            rows = rows,
            layout = layout,
            laidOut = edits.zones != null,
            original = start(layer, layered.input, edits),
            scanLists = layered.output.scanLists.map { it.name }.distinct().sorted(),
            unused = edits.channelIds().filterNot { it in present }.sorted(),
            networks = if (recipe.ownerId == viewer.id) catalogService.talkgroupNetworks(viewer.id!!) else emptyList(),
            layers = layers(recipe),
            settingSpecs = runCatching { specs(recipe, layer) }.getOrDefault(emptyList()),
            radioSettings = edits.radioSettings.filterValues { it != null }.mapValues { it.value!! },
            zoneSettings = edits.zoneSettings.mapValues { (_, values) -> values.filterValues { it != null }.mapValues { it.value!! } },
            scanLayout = scanLayout(layer, layered.input, edits),
            scanLaidOut = edits.scanLists != null,
            scanOriginal = scanLayout(layer, layered.input, edits.withScanLayout(null)).lists.map { it.id }.toSet(),
            hasScanLists = profile == null || hasScanLists(profile),
        )
    }

    /** Whether radio [profile] keeps scan lists (ADR-0050, amendment for 15b). */
    private fun hasScanLists(profile: DeviceProfile): Boolean = DeviceFeature.SCAN_LISTS in profile.features

    /** Removes every edit of channel [channelId] in this layer, as for an edit whose channel is gone. */
    fun forget(viewer: Account, recipeId: Long, layer: String, channelId: String): CodeplugEditsView {
        val recipe = owned(viewer, recipeId, layer, channelId)
        return save(viewer, recipe, layer) { it.without(channelId) }
    }

    /** Removes every channel field edit and hidden channel of the layer, keeping its zone layout. */
    fun undoChannels(viewer: Account, recipeId: Long, layer: String): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        return save(viewer, recipe, layer) { it.withoutChannelEdits() }
    }

    /**
     * The radio-only settings radio layer [layer]'s target offers (ADR-0047); none for the common layer.
     *
     * @throws NoSuchElementException if the viewer can neither own nor read the recipe, or it has no such layer
     * @throws GenerationRefusedException when the layer's target is not loaded
     */
    fun settingSpecs(viewer: Account, recipeId: Long, layer: String): List<ParameterSpec> {
        val recipe = recipeService.readable(viewer, recipeId)
        checkLayer(recipe, layer)
        return specs(recipe, layer)
    }

    /**
     * Sets radio-only settings of radio layer [layer] (ADR-0047) at [level]: the whole radio, zone [id]
     * (a fitted zone's id) or channel [id]. Each value is checked against the target's settings; a null
     * value clears a key. A zone or channel the codeplug lacks is kept, and reported when generating.
     *
     * @throws CodeplugEditException naming each key refused, or for the common layer; nothing is saved then
     * @throws NoSuchElementException if the recipe is not the viewer's, or has no such layer
     */
    fun setSettings(
        viewer: Account,
        recipeId: Long,
        layer: String,
        level: SettingsLevel,
        id: String?,
        values: Map<String, String?>,
    ): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        if (layer == CodeplugEdits.COMMON) throw CodeplugEditException(mapOf("layer" to "is the common layer, which has no radio-only settings: name a radio"))
        if (level != SettingsLevel.RADIO && (id.isNullOrBlank() || id.length > EDIT_MAX_ID)) {
            throw CodeplugEditException(mapOf("${level.name.lowercase()}Id" to "is not a ${level.name.lowercase()} id"))
        }
        if (values.isEmpty()) throw CodeplugEditException(mapOf("settings" to "are required: one or more of ${specs(recipe, layer).joinToString { it.key }}"))
        val checked = ChannelSettingsResolver.check(specs(recipe, layer), values)
        val edits = recipeService.codeplugEdits(recipe, layer).let {
            when (level) {
                SettingsLevel.RADIO -> it.withRadioSettings(checked)
                SettingsLevel.ZONE -> it.withZoneSettings(id!!, checked)
                SettingsLevel.CHANNEL -> it.withChannelSettings(id!!, checked)
            }
        }
        recipeService.saveCodeplugEdits(recipe, layer, edits)
        return CodeplugEditsView.of(layer, edits)
    }

    /** The settings of [layer]'s target; none for the common layer. */
    private fun specs(recipe: Recipe, layer: String): List<ParameterSpec> {
        if (layer == CodeplugEdits.COMMON) return emptyList()
        val target = recipe.targets.first { it.value == layer }
        return try {
            builder.settingSpecs(target, recipeService.resolve(target).second)
        } catch (e: IllegalStateException) {
            throw GenerationRefusedException("The radio's settings cannot be read: ${e.message}.")
        }
    }

    /** Removes every edit of the layer. */
    fun reset(viewer: Account, recipeId: Long, layer: String): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        recipeService.saveCodeplugEdits(recipe, layer, CodeplugEdits())
        return CodeplugEditsView.of(layer, CodeplugEdits())
    }

    /**
     * The layer's codeplug with [edits] as its own: what they apply to and what they make. The common
     * layer's input is the transforms' codeplug; a radio's is the common layer's result fitted to it.
     */
    private fun layered(viewer: Account, recipe: Recipe, layer: String, edits: CodeplugEdits): Layered = try {
        if (layer == CodeplugEdits.COMMON) {
            val built = builder.build(viewer, recipe, CodeplugBuilder.PREVIEW_SETTINGS, CodeplugBuilder.NO_RADIO)
            Layered(built.transformed, built.ir, null, ResolvedSettings.NONE, built.selection.candidates::candidate)
        } else {
            val profile = recipeService.resolve(recipe.targets.first { it.value == layer }).second
            val built = builder.build(viewer, recipe, CodeplugBuilder.PREVIEW_SETTINGS, profile, layer)
            val target = recipe.targets.first { it.value == layer }
            val fitted = CodeplugBuilder.fit(built.ir, profile, layer, edits, builder.settingSpecs(target, profile))
            Layered(fitted.input, fitted.ir, profile, fitted.settings, built.selection.candidates::candidate)
        }
    } catch (e: IllegalStateException) {
        throw GenerationRefusedException("The codeplug cannot be built: ${e.message}.")
    }

    /**
     * The editor's layers: common, then each target of the recipe, named by its radio alone (the
     * plugin's name too where two targets share a radio).
     */
    private fun layers(recipe: Recipe): List<EditorLayer> {
        val targets = recipeService.targetPreviews(recipe)
        val radios = targets.map { it.label.substringAfter(": ") }
        val edited = recipeService.editedCodeplugLayers(recipe)
        return listOf(EditorLayer(CodeplugEdits.COMMON, "Common", null, "Every radio of the recipe", CodeplugEdits.COMMON in edited)) +
            targets.mapIndexed { i, target ->
                val short = radios[i].takeIf { radios.count { it == radios[i] } == 1 } ?: target.label
                EditorLayer(target.value, short, layerProfile(recipe, target.value)?.limits, target.label, target.value in edited)
            }
    }

    /** The device profile of radio layer [layer], or null for the common layer or a target not loaded. */
    private fun layerProfile(recipe: Recipe, layer: String): DeviceProfile? =
        recipe.targets.firstOrNull { it.value == layer }?.let { runCatching { recipeService.resolve(it).second }.getOrNull() }

    /**
     * Refuses a radio layer's change from [before] to [after] when it takes the radio past its
     * profile, naming the limit; a breach that was there before isn't this change's.
     */
    private fun checkRadio(layered: Layered, layer: String, before: CodeplugEdits, after: CodeplugEdits) {
        val profile = layered.profile ?: return
        val editor = CodeplugEditor(CodeplugEditor.stage(layer))
        val errors = RadioLimitCheck(profile).added(editor.apply(layered.input, before).first, editor.apply(layered.input, after).first)
        if (errors.isNotEmpty()) throw CodeplugEditException(errors)
    }

    /**
     * @property input what the layer's edits apply to
     * @property output what they make, fitted again for a radio layer
     * @property profile the radio's device profile; null for the common layer
     * @property settings a radio layer's radio-only settings resolved over [output]
     * @property candidate the pool record a channel was made from, by candidate id
     */
    private data class Layered(
        val input: CodeplugIR,
        val output: CodeplugIR,
        val profile: DeviceProfile?,
        val settings: ResolvedSettings,
        val candidate: (String) -> Candidate? = { null },
    )

    private fun owned(viewer: Account, recipeId: Long, layer: String, channelId: String): Recipe {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(recipe, layer)
        if (channelId.isBlank() || channelId.length > EDIT_MAX_ID) throw CodeplugEditException(mapOf("channelId" to "is not a channel id"))
        return recipe
    }

    /** Saves [change] of the layer's edits; a radio layer's is checked against its profile first. */
    private fun save(viewer: Account, recipe: Recipe, layer: String, change: (CodeplugEdits) -> CodeplugEdits): CodeplugEditsView {
        val before = recipeService.codeplugEdits(recipe, layer)
        val edits = change(before)
        if (layer != CodeplugEdits.COMMON) checkRadio(layered(viewer, recipe, layer, before), layer, before, edits)
        recipeService.saveCodeplugEdits(recipe, layer, edits)
        return CodeplugEditsView.of(layer, edits)
    }

    /** The pool page of a candidate (`repeater-12`, `simplex-3`); null for none. */
    private fun poolPath(candidateId: String?): String? = when {
        candidateId == null -> null
        candidateId.startsWith("repeater-") -> "/pool/repeaters/${candidateId.removePrefix("repeater-")}"
        candidateId.startsWith("simplex-") -> "/pool/simplex/${candidateId.removePrefix("simplex-")}"
        else -> null
    }

    /** The layers are `common` and one per target of the recipe. */
    private fun checkLayer(recipe: Recipe, layer: String) {
        if (layer != CodeplugEdits.COMMON && recipe.targets.none { it.value == layer }) throw NoSuchElementException("no codeplug edit layer $layer")
    }
}
