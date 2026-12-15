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

import io.brulejr.recipe.Recipe

/**
 * A layer of a recipe's codeplug as the editor shows it (ADR-0045).
 *
 * @property owned whether the viewer owns the recipe and so can change its edits
 * @property rows every channel the transforms made, in the layout's order, hidden ones included
 * @property layout the zones as they apply: the edited layout, or the transforms' zones
 * @property laidOut whether the layer has an edited layout
 * @property scanLists the scan list names the edited codeplug has, for the editor's suggestions
 * @property unused the edited channel ids the codeplug lacks now
 */
data class CodeplugEditorView(
    val recipe: Recipe,
    val layer: String,
    val owned: Boolean,
    val rows: List<EditorRow>,
    val layout: ZoneLayout,
    val laidOut: Boolean,
    val scanLists: List<String>,
    val unused: List<String>,
) {
    /** The zones, by id and name, in order. */
    val zones: List<Pair<String, String>> get() = layout.zones.map { it.id to it.name }

    /**
     * The rows [filter] picks: every row (`""`), a zone's by id in its order (a channel in several
     * zones shows in each), those in no zone (`none`) or the hidden ones (`hidden`).
     */
    fun rows(filter: String): List<EditorRow> = when (filter) {
        "" -> rows
        NONE -> rows.filter { it.zoneId == null }
        HIDDEN -> rows.filter { it.hidden }
        else -> {
            val byId = rows.associateBy { it.channel.id }
            layout.zones.firstOrNull { it.id == filter }?.channelIds.orEmpty().mapNotNull { byId[it] }
        }
    }

    /** [filter] when it still picks something this editor has, else every row (`""`). */
    fun filter(filter: String): String =
        if (filter == "" || filter == NONE || filter == HIDDEN || layout.zones.any { it.id == filter }) filter else ""

    /** Whether [filter] picks one zone, whose channels can then be moved up and down. */
    fun isZone(filter: String): Boolean = layout.zones.any { it.id == filter }

    /** How many channels zone [zoneId] holds. */
    fun count(zoneId: String): Int = layout.zones.firstOrNull { it.id == zoneId }?.channelIds?.size ?: 0

    companion object {
        const val NONE = "none"
        const val HIDDEN = "hidden"
    }
}
