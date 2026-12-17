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

import io.brulejr.pluginapi.place.Places

/**
 * A recipe as the form and the REST API send it. Checkboxes absent from a post are false, so
 * [NEW] holds the defaults a new recipe's form starts with.
 *
 * @property targets the targets in order, each a target plugin and device profile, `target-qdmr/dm32uv`
 * @property regions regions separated by commas
 * @property contactCountries the contacts' countries, separated by commas, as the contact source spells them
 * @property contactRegions the contacts' regions, separated by commas
 * @property contactLimit at most how many contacts, as typed; blank for as many as the radio holds
 */
data class RecipeForm(
    val name: String = "",
    val targets: List<String> = emptyList(),
    val sourceIds: List<Long> = emptyList(),
    val includeManual: Boolean = false,
    val country: String? = null,
    val regions: String? = null,
    val includeSimplex: Boolean = false,
    val networks: String? = null,
    val modes: List<String> = emptyList(),
    val power: String? = null,
    val bandwidth: String? = null,
    val contactsEnabled: Boolean = false,
    val contactCountries: String? = null,
    val contactRegions: String? = null,
    val contactLimit: String? = null,
) {
    fun regionList(): List<String> = list(regions)

    fun networkList(): List<String> = list(networks)

    fun contactCountryList(): List<String> = list(contactCountries)

    fun contactRegionList(): List<String> = list(contactRegions)

    /**
     * This form, as saved, with the Sources tab's fields from [posted]: the name, the sources and the contacts (ADR-0048,
     * amendment for 13f). Each tab posts only its own fields, so the rest stay as saved.
     */
    fun withSources(posted: RecipeForm): RecipeForm = copy(
        name = posted.name,
        sourceIds = posted.sourceIds,
        includeManual = posted.includeManual,
        contactsEnabled = posted.contactsEnabled,
        contactCountries = posted.contactCountries,
        contactRegions = posted.contactRegions,
        contactLimit = posted.contactLimit,
    )

    /** This form, as saved, with the Filters tab's fields from [posted]: places, networks and modes, channel defaults. */
    fun withFilters(posted: RecipeForm): RecipeForm = copy(
        country = posted.country,
        regions = posted.regions,
        includeSimplex = posted.includeSimplex,
        networks = posted.networks,
        modes = posted.modes,
        power = posted.power,
        bandwidth = posted.bandwidth,
    )

    private fun list(text: String?): List<String> = text.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    companion object {
        val MODES = listOf("DMR", "FM")

        val NEW = RecipeForm(includeManual = true, includeSimplex = true, modes = MODES)

        fun of(recipe: Recipe) = RecipeForm(
            name = recipe.name,
            targets = recipe.targets.map { it.value },
            sourceIds = recipe.spec.selection.sourceIds,
            includeManual = recipe.spec.selection.includeManual,
            country = recipe.spec.selection.country,
            regions = recipe.spec.selection.regions.joinToString(", ") { Places.shortRegion(it)!! },
            includeSimplex = recipe.spec.selection.includeSimplex,
            networks = recipe.spec.selection.networks.joinToString(", "),
            modes = recipe.spec.selection.modes.ifEmpty { MODES },
            power = recipe.spec.power().name,
            bandwidth = recipe.spec.bandwidth().name,
            contactsEnabled = recipe.spec.contacts.enabled,
            contactCountries = recipe.spec.contacts.countries.joinToString(", "),
            contactRegions = recipe.spec.contacts.regions.joinToString(", ") { Places.shortRegion(it)!! },
            contactLimit = recipe.spec.contacts.limit?.toString(),
        )
    }
}
