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

package io.brulejr.pluginapi.place

import java.text.Normalizer
import java.util.Locale

/**
 * Normalized countries, regions and networks (ADR-0027), shared by the core and plugins:
 * - countries as ISO 3166-1 alpha-2 (`US`), from a code or an English name;
 * - regions as ISO 3166-2 (`US-VT`) for the United States and Canada, from the postal
 *   code, the name or the ISO code; other regions as given;
 * - networks through a fixed alias list (`BM` → `BrandMeister`).
 *
 * Everything else is kept as given, trimmed; blank text is null.
 */
object Places {

    /** ISO 3166-1 alpha-2 for [text], or [text] trimmed when it is not a known country. */
    fun country(text: String?): String? {
        val value = text?.trim()?.ifEmpty { null } ?: return null
        return COUNTRIES[key(value)] ?: value
    }

    /** Whether [text] is (or normalizes to) an ISO 3166-1 alpha-2 code. */
    fun isCountryCode(text: String?): Boolean = country(text)?.let { CODE.matches(it) } ?: false

    /**
     * ISO 3166-2 for [text] in [country] (any spelling [country] accepts), or [text] trimmed
     * when the region is not known. With no country, the United States, then Canada, is tried.
     */
    fun region(text: String?, country: String? = null): String? {
        val value = text?.trim()?.ifEmpty { null } ?: return null
        val lists = when (country(country)) {
            null -> listOf(US_REGIONS, CA_REGIONS)
            "US" -> listOf(US_REGIONS)
            "CA" -> listOf(CA_REGIONS)
            else -> emptyList()
        }
        val k = key(value)
        return lists.firstNotNullOfOrNull { it[k] } ?: value
    }

    /** The region as shown on pages: `US-VT` → `VT`; anything else as given. */
    fun shortRegion(region: String?): String? {
        val value = region ?: return null
        return if (ISO_REGION.matches(value) && value.substring(0, 2) in setOf("US", "CA")) value.substring(3) else value
    }

    /** The region's English name for a known ISO 3166-2 code, e.g. `Vermont`; null otherwise. */
    fun regionName(region: String?): String? = region?.let { REGION_NAMES[it] }

    /** The network's usual spelling for a known alias; [text] trimmed otherwise; null for none. */
    fun network(text: String?): String? {
        val value = text?.trim()?.ifEmpty { null } ?: return null
        val k = key(value)
        if (k in NO_NETWORK) return null
        return NETWORKS[k] ?: value
    }

    /** Lowercase, without accents, and with runs of spaces, dots, dashes and underscores as one space. */
    private fun key(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\s._-]+"), " ")
            .trim()

    private val CODE = Regex("^[A-Z]{2}$")
    private val ISO_REGION = Regex("^[A-Z]{2}-[A-Z0-9]{1,3}$")

    private val COUNTRIES: Map<String, String> = buildMap {
        Locale.getISOCountries().forEach { code ->
            val locale = Locale.of("", code)
            put(key(code), code)
            runCatching { locale.isO3Country }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { put(key(it), code) }
            put(key(locale.getDisplayCountry(Locale.ENGLISH)), code)
        }
        listOf(
            "United States of America" to "US", "USA" to "US", "U.S.A." to "US", "U.S." to "US", "America" to "US",
            "UK" to "GB", "Great Britain" to "GB", "England" to "GB", "Scotland" to "GB", "Wales" to "GB",
            "Northern Ireland" to "GB", "Russia" to "RU", "South Korea" to "KR", "Korea, Republic of" to "KR",
            "Czech Republic" to "CZ", "Holland" to "NL", "The Netherlands" to "NL",
        ).forEach { (name, code) -> put(key(name), code) }
    }

    /** ISO code → (postal code, name), for the United States. */
    private val US = listOf(
        "AL" to "Alabama", "AK" to "Alaska", "AZ" to "Arizona", "AR" to "Arkansas", "CA" to "California",
        "CO" to "Colorado", "CT" to "Connecticut", "DE" to "Delaware", "FL" to "Florida", "GA" to "Georgia",
        "HI" to "Hawaii", "ID" to "Idaho", "IL" to "Illinois", "IN" to "Indiana", "IA" to "Iowa", "KS" to "Kansas",
        "KY" to "Kentucky", "LA" to "Louisiana", "ME" to "Maine", "MD" to "Maryland", "MA" to "Massachusetts",
        "MI" to "Michigan", "MN" to "Minnesota", "MS" to "Mississippi", "MO" to "Missouri", "MT" to "Montana",
        "NE" to "Nebraska", "NV" to "Nevada", "NH" to "New Hampshire", "NJ" to "New Jersey", "NM" to "New Mexico",
        "NY" to "New York", "NC" to "North Carolina", "ND" to "North Dakota", "OH" to "Ohio", "OK" to "Oklahoma",
        "OR" to "Oregon", "PA" to "Pennsylvania", "RI" to "Rhode Island", "SC" to "South Carolina",
        "SD" to "South Dakota", "TN" to "Tennessee", "TX" to "Texas", "UT" to "Utah", "VT" to "Vermont",
        "VA" to "Virginia", "WA" to "Washington", "WV" to "West Virginia", "WI" to "Wisconsin", "WY" to "Wyoming",
        "DC" to "District of Columbia", "AS" to "American Samoa", "GU" to "Guam", "MP" to "Northern Mariana Islands",
        "PR" to "Puerto Rico", "UM" to "United States Minor Outlying Islands", "VI" to "Virgin Islands",
    )

    /** ISO code → name, for Canada (the ISO codes are the postal codes). */
    private val CA = listOf(
        "AB" to "Alberta", "BC" to "British Columbia", "MB" to "Manitoba", "NB" to "New Brunswick",
        "NL" to "Newfoundland and Labrador", "NS" to "Nova Scotia", "NT" to "Northwest Territories", "NU" to "Nunavut",
        "ON" to "Ontario", "PE" to "Prince Edward Island", "QC" to "Quebec", "SK" to "Saskatchewan", "YT" to "Yukon",
    )

    private fun regions(country: String, list: List<Pair<String, String>>, aliases: List<Pair<String, String>>): Map<String, String> =
        buildMap {
            list.forEach { (code, name) ->
                val iso = "$country-$code"
                put(key(code), iso)
                put(key(iso), iso)
                put(key(name), iso)
            }
            aliases.forEach { (alias, code) -> put(key(alias), "$country-$code") }
        }

    private val US_REGIONS = regions(
        "US", US,
        listOf("Washington DC" to "DC", "Washington D.C." to "DC", "D.C." to "DC", "US Virgin Islands" to "VI", "U.S. Virgin Islands" to "VI"),
    )

    private val CA_REGIONS = regions(
        "CA", CA,
        listOf("Newfoundland" to "NL", "PEI" to "PE", "Yukon Territory" to "YT", "PQ" to "QC", "Que" to "QC", "NF" to "NL"),
    )

    private val REGION_NAMES: Map<String, String> =
        US.associate { (code, name) -> "US-$code" to name } + CA.associate { (code, name) -> "CA-$code" to name }

    private val NETWORKS: Map<String, String> = listOf(
        "BM" to "BrandMeister", "Brandmeister" to "BrandMeister", "Brand Meister" to "BrandMeister",
        "DMR-plus" to "DMR+", "DMRplus" to "DMR+", "DMR+" to "DMR+", "DMR plus" to "DMR+",
        "TGIF" to "TGIF", "DMR-MARC" to "DMR-MARC", "DMRMARC" to "DMR-MARC", "MARC" to "DMR-MARC",
    ).associate { (alias, name) -> key(alias) to name }

    private val NO_NETWORK = setOf("none", "n/a", "na", "-")
}
