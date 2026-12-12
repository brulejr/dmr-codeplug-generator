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

import io.brulejr.pluginapi.source.ContactFilter

/**
 * The `contacts` part of a recipe's spec (ADR-0025): off by default; when on, which contact
 * source, the countries and regions as that source spells them, and at most how many.
 *
 * @property limit the recipe's own maximum; null means as many as the radio holds
 */
data class RecipeContacts(
    val enabled: Boolean = false,
    val pluginId: String = DEFAULT_PLUGIN,
    val countries: List<String> = emptyList(),
    val regions: List<String> = emptyList(),
    val limit: Int? = null,
) {
    /** How many contacts go into the codeplug at most: the smaller of [limit] and the radio's. */
    fun cap(deviceMax: Int?): Int? = listOfNotNull(limit, deviceMax).minOrNull()

    /** Whether the radio's maximum, not the recipe's own, sets the cap. */
    fun cappedByDevice(deviceMax: Int?): Boolean = deviceMax != null && (limit == null || limit > deviceMax)

    /** The filter to read with; one contact past [cap] is read so a cut can be noticed. */
    fun filter(deviceMax: Int?): ContactFilter = ContactFilter(
        countries = countries.toSet(),
        regions = regions.toSet(),
        limit = cap(deviceMax)?.plus(1),
    )

    companion object {
        const val DEFAULT_PLUGIN = "source-radioid-contacts"
    }
}
