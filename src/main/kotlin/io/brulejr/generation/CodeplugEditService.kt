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
import io.brulejr.recipe.Recipe
import io.brulejr.recipe.RecipeService

/**
 * A recipe's hand edits to its codeplug (ADR-0045): read by whoever can read the recipe, changed
 * only by its owner. Values are checked when saved; the edits are replayed by [CodeplugBuilder].
 * Step 10a offers the common layer alone.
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
        val built = try {
            builder.build(viewer, recipe, CodeplugBuilder.PREVIEW_SETTINGS, CodeplugBuilder.NO_RADIO)
        } catch (e: IllegalStateException) {
            throw GenerationRefusedException("The codeplug cannot be built: ${e.message}.")
        }
        val present = built.transformed.channels.map { it.id }.toSet()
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

    /** Removes every edit of the layer. */
    fun reset(viewer: Account, recipeId: Long, layer: String): CodeplugEditsView {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(layer)
        recipeService.saveCodeplugEdits(recipe, layer, CodeplugEdits())
        return CodeplugEditsView.of(layer, CodeplugEdits())
    }

    private fun owned(viewer: Account, recipeId: Long, layer: String, channelId: String): Recipe {
        val recipe = recipeService.recipe(viewer, recipeId)
        checkLayer(layer)
        if (channelId.isBlank() || channelId.length > MAX_ID) throw CodeplugEditException(mapOf("channelId" to "is not a channel id"))
        return recipe
    }

    private fun save(recipe: Recipe, layer: String, change: (CodeplugEdits) -> CodeplugEdits): CodeplugEditsView {
        val edits = change(recipeService.codeplugEdits(recipe, layer))
        recipeService.saveCodeplugEdits(recipe, layer, edits)
        return CodeplugEditsView.of(layer, edits)
    }

    private fun checkLayer(layer: String) {
        if (layer != CodeplugEdits.COMMON) throw NoSuchElementException("no codeplug edit layer $layer")
    }

    private companion object {
        const val MAX_ID = 100
    }
}
