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
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.recipe.LayoutZone
import io.brulejr.recipe.Recipe
import io.brulejr.recipe.RecipeService

/**
 * A recipe's hand edits to its codeplug (ADR-0045): read by whoever can read the recipe, changed
 * only by its owner. Values are checked when saved; the edits are replayed by [CodeplugBuilder].
 * The common layer is the only one until step 10e.
 */
class CodeplugEditService(private val recipeService: RecipeService, private val builder: CodeplugBuilder) {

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
        val present = build(viewer, recipe).transformed.channels.map { it.id }.toSet()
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
        val next = change(CodeplugEditor.layout(transformed, edits), CodeplugEditor.layout(transformed, CodeplugEdits()))
        return setLayout(viewer, recipeId, layer, next.zones, next.unzoned)
    }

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
        val transformed = built.transformed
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
            original = CodeplugEditor.layout(transformed, CodeplugEdits()),
            scanLists = built.ir.scanLists.map { it.name }.distinct().sorted(),
            unused = edits.channelIds().filterNot { it in present }.sorted(),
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
