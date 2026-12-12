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

/**
 * A recipe as the form and the REST API send it. Checkboxes absent from a post are false, so
 * [NEW] holds the defaults a new recipe's form starts with.
 *
 * @property target the target plugin and device profile, `target-qdmr/qdmr-generic`
 * @property regions regions separated by commas
 */
data class RecipeForm(
    val name: String = "",
    val target: String? = null,
    val sourceIds: List<Long> = emptyList(),
    val includeManual: Boolean = false,
    val country: String? = null,
    val regions: String? = null,
    val includeSimplex: Boolean = false,
) {
    fun regionList(): List<String> = regions.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    companion object {
        val NEW = RecipeForm(includeManual = true, includeSimplex = true)

        fun of(recipe: Recipe) = RecipeForm(
            name = recipe.name,
            target = recipe.target,
            sourceIds = recipe.spec.selection.sourceIds,
            includeManual = recipe.spec.selection.includeManual,
            country = recipe.spec.selection.country,
            regions = recipe.spec.selection.regions.joinToString(", "),
            includeSimplex = recipe.spec.selection.includeSimplex,
        )
    }
}
