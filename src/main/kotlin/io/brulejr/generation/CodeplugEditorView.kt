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
 * @property rows every channel the transforms made, in their order, hidden ones included
 * @property zones the transforms' zones, by id, in order
 * @property scanLists the scan list names the edited codeplug has, for the editor's suggestions
 * @property unused the edited channel ids the codeplug lacks now
 */
data class CodeplugEditorView(
    val recipe: Recipe,
    val layer: String,
    val owned: Boolean,
    val rows: List<EditorRow>,
    val zones: List<Pair<String, String>>,
    val scanLists: List<String>,
    val unused: List<String>,
) {
    /** The rows [filter] picks: every row (`""`), a zone's by id, those in no zone (`none`) or the hidden ones (`hidden`). */
    fun rows(filter: String): List<EditorRow> = when (filter) {
        "" -> rows
        NONE -> rows.filter { it.zoneId == null }
        HIDDEN -> rows.filter { it.hidden }
        else -> rows.filter { it.zoneId == filter }
    }

    companion object {
        const val NONE = "none"
        const val HIDDEN = "hidden"
    }
}
