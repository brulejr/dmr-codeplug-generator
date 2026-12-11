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

package io.brulejr.pluginapi.source

import io.brulejr.pluginapi.radio.DmrLimits
import io.brulejr.pluginapi.radio.GeoPoint
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.Tone

/**
 * A repeater as one source reports it, normalized to PLAN.md §4.1 units. Frequencies are the
 * radio's: `rxHz` is the repeater's output (ADR-0012). The `catalog` feature merges it.
 *
 * @property nativeKey identifies the record within its source, across runs
 * @property callsign null when the source does not know it; users can add it in the pool
 * @property country ISO 3166-1 alpha-2, upper case
 */
data class SourceRepeater(
    val nativeKey: String,
    val callsign: String?,
    val name: String,
    val rxHz: Long,
    val txHz: Long,
    val mode: RepeaterMode,
    val colorCode: Int? = null,
    val rxTone: Tone? = null,
    val txTone: Tone? = null,
    val location: GeoPoint? = null,
    val city: String? = null,
    val region: String? = null,
    val country: String? = null,
    val network: String? = null,
    val status: RepeaterStatus = RepeaterStatus.UNKNOWN,
) {
    init {
        require(nativeKey.isNotBlank()) { "repeater $name needs a native key" }
        require(name.isNotBlank()) { "repeater '$nativeKey' needs a name" }
        require(callsign == null || callsign.isNotBlank()) { "repeater '$nativeKey': a callsign, if given, cannot be blank" }
        require(rxHz > 0 && txHz > 0) { "repeater $name needs positive frequencies" }
        require(mode == RepeaterMode.FM || colorCode in DmrLimits.COLOR_CODES) { "DMR repeater $name needs a color code 0 to 15" }
        require(country == null || COUNTRY.matches(country)) { "repeater $name: country '$country' is not an ISO alpha-2 code" }
    }

    private companion object {
        val COUNTRY = Regex("^[A-Z]{2}$")
    }
}
