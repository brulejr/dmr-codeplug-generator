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
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.recipe.LayoutZone
import io.brulejr.recipe.Recipe
import io.brulejr.recipe.RecipeService

/**
 * A recipe's hand edits to its codeplug (ADR-0045): read by whoever can read the recipe, changed
 * only by its owner. Values are checked when saved; the edits are replayed by [CodeplugBuilder].
 * The common layer is the only one until step 10e.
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
        checkLayer(layer)
        val edits = recipeService.codeplugEdits(recipe, layer)
        if (edits.isEmpty()) return CodeplugEditsView.of(layer, edits, emptyList())
        val present = base(layer, build(viewer, recipe).transformed, edits).channels.map { it.id }.toSet()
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
            return save(recipe, layer) { it.withAdded(added.copy(fields = checked)) }
        }
        val checked = fields.mapValues { (field, value) -> checkChannelField(field, value) }
        val errors = checked.filterValues { it.isFailure }.mapValues { it.value.exceptionOrNull()!!.message!! }
        if (errors.isNotEmpty()) throw CodeplugEditException(errors)
        return save(recipe, layer) { it.withFields(channelId, checked.mapValues { (_, value) -> value.getOrNull() }) }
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
        return save(recipe, layer) { it.withoutField(channelId, field) }
    }

    /** Hides channel [channelId] in this layer, or shows it again. */
    fun setHidden(viewer: Account, recipeId: Long, layer: String, channelId: String, hidden: Boolean): CodeplugEditsView {
        val recipe = owned(viewer, recipeId, layer, channelId)
        return save(recipe, layer) { it.withHidden(channelId, hidden) }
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
        checkLayer(layer)
        val trimmed = zones.map { it.copy(id = it.id.trim(), name = it.name.trim().replace(Regex("\\s+"), " ")) }
        val errors = checkLayout(trimmed, unzoned)
        if (errors.isNotEmpty()) throw CodeplugEditException(errors)
        return save(recipe, layer) { it.withLayout(trimmed, unzoned.distinct()) }
    }

    /** Drops the layer's zone layout, so the transforms' zones show again. */
    fun undoLayout(viewer: Account, recipeId: Long, layer: String): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(layer)
        return save(recipe, layer) { it.withLayout(null) }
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
        checkLayer(layer)
        val edits = recipeService.codeplugEdits(recipe, layer)
        val transformed = build(viewer, recipe).transformed
        val next = change(CodeplugEditor.layout(base(layer, transformed, edits), edits), start(layer, transformed, edits))
        return setLayout(viewer, recipeId, layer, next.zones, next.unzoned)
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
        checkLayer(layer)
        val edits = recipeService.codeplugEdits(recipe, layer)
        if (edits.added.size >= EDIT_MAX_ADDED) throw CodeplugEditException(mapOf("channels" to "are at most $EDIT_MAX_ADDED added by hand"))
        val checked = checkAdded(viewer, input)
        val layout = CodeplugEditor.layout(base(layer, build(viewer, recipe).transformed, edits), edits)
        if (zoneId != null && layout.zones.none { it.id == zoneId }) throw CodeplugEditException(mapOf("zone" to "is not one of the zones"))
        val channel = AddedChannel(edits.nextAddedId(), zoneId, checked)
        var next = edits.withAdded(channel)
        if (edits.zones != null) {
            next = if (zoneId == null) next.withLayout(edits.zones, edits.unzoned + channel.id)
            else next.withLayout(edits.zones!!.map { if (it.id == zoneId) it.copy(channelIds = it.channelIds + channel.id) else it }, edits.unzoned)
        }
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
        return save(recipe, layer) { it.withoutAdded(channelId) }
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
        checkLayer(layer)
        val edits = recipeService.codeplugEdits(recipe, layer)
        val built = build(viewer, recipe)
        val transformed = base(layer, built.transformed, edits)
        val layout = CodeplugEditor.layout(transformed, edits)
        val edited = PreviewChannel.of(built.ir).associateBy { it.id }
        val zoneNames = layout.zones.associate { it.id to it.name }
        val sources = transformed.channels.associate { it.id to it.provenance?.candidateId }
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
            )
        }
        val present = transformed.channels.map { it.id }.toSet()
        return CodeplugEditorView(
            recipe = recipe,
            layer = layer,
            owned = recipe.ownerId == viewer.id,
            rows = rows,
            layout = layout,
            laidOut = edits.zones != null,
            original = start(layer, built.transformed, edits),
            scanLists = built.ir.scanLists.map { it.name }.distinct().sorted(),
            unused = edits.channelIds().filterNot { it in present }.sorted(),
            networks = if (recipe.ownerId == viewer.id) catalogService.talkgroupNetworks(viewer.id!!) else emptyList(),
        )
    }

    /** Removes every edit of channel [channelId] in this layer, as for an edit whose channel is gone. */
    fun forget(viewer: Account, recipeId: Long, layer: String, channelId: String): CodeplugEditsView {
        val recipe = owned(viewer, recipeId, layer, channelId)
        return save(recipe, layer) { it.without(channelId) }
    }

    /** Removes every channel field edit and hidden channel of the layer, keeping its zone layout. */
    fun undoChannels(viewer: Account, recipeId: Long, layer: String): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(layer)
        return save(recipe, layer) { it.withoutChannelEdits() }
    }

    /** Removes every edit of the layer. */
    fun reset(viewer: Account, recipeId: Long, layer: String): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(layer)
        recipeService.saveCodeplugEdits(recipe, layer, CodeplugEdits())
        return CodeplugEditsView.of(layer, CodeplugEdits())
    }

    private fun build(viewer: Account, recipe: Recipe): BuiltCodeplug = try {
        builder.build(viewer, recipe, CodeplugBuilder.PREVIEW_SETTINGS, CodeplugBuilder.NO_RADIO)
    } catch (e: IllegalStateException) {
        throw GenerationRefusedException("The codeplug cannot be built: ${e.message}.")
    }

    private fun owned(viewer: Account, recipeId: Long, layer: String, channelId: String): Recipe {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(layer)
        if (channelId.isBlank() || channelId.length > EDIT_MAX_ID) throw CodeplugEditException(mapOf("channelId" to "is not a channel id"))
        return recipe
    }

    private fun save(recipe: Recipe, layer: String, change: (CodeplugEdits) -> CodeplugEdits): CodeplugEditsView {
        val edits = change(recipeService.codeplugEdits(recipe, layer))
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

    private fun checkLayer(layer: String) {
        if (layer != CodeplugEdits.COMMON) throw NoSuchElementException("no codeplug edit layer $layer")
    }
}
