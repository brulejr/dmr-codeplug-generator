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

package io.brulejr.plugins.source.csvimport

import io.brulejr.pluginapi.radio.DmrLimits
import io.brulejr.pluginapi.radio.GeoPoint
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import java.math.BigDecimal

// Reading single CSV values (PLAN.md §6.4). Each function throws IllegalArgumentException
// with a message for the run warning.

private val MHZ = Regex("^\\d{1,4}(\\.\\d{1,6})?$")
private val CTCSS = Regex("^\\d{2,3}(\\.\\d)?$")
private val DCS = Regex("^D?([0-7]{3})([NI])?$", RegexOption.IGNORE_CASE)
private val COUNTRY = Regex("^[A-Za-z]{2}$")
private val PLAN_SLOT = Regex("^TS([12])\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE)

/** `145.230000` to hertz. */
fun parseMhz(column: String, text: String): Long {
    require(MHZ.matches(text)) { "$column '$text' is not a frequency in MHz with up to 6 decimals" }
    val hz = BigDecimal(text).movePointRight(6).longValueExact()
    require(hz > 0) { "$column must be above 0" }
    return hz
}

fun parseColorCode(text: String): Int {
    val code = text.toIntOrNull()
    require(code != null && code in DmrLimits.COLOR_CODES) { "color_code '$text' is not 0 to 15" }
    return code
}

/** A CTCSS tone in hertz, e.g. `100.0`. */
fun parseCtcss(column: String, text: String): Tone {
    require(CTCSS.matches(text)) { "$column '$text' is not a CTCSS tone in Hz, such as 100.0" }
    val deciHz = BigDecimal(text).movePointRight(1).intValueExact()
    return try {
        Tone.Ctcss(deciHz)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("$column: ${e.message}")
    }
}

/** A DCS code: `D023N`, `D023I`, or `023` for normal. */
fun parseDcs(column: String, text: String): Tone {
    val match = DCS.matchEntire(text) ?: throw IllegalArgumentException("$column '$text' is not a DCS code such as D023N or D023I")
    return Tone.Dcs(match.groupValues[1].toInt(), match.groupValues[2].equals("I", ignoreCase = true))
}

/** The tone from a CTCSS and a DCS column, of which at most one may be set. */
fun parseTone(ctcssColumn: String, ctcss: String?, dcsColumn: String, dcs: String?): Tone? {
    require(ctcss == null || dcs == null) { "$ctcssColumn and $dcsColumn cannot both be set" }
    return ctcss?.let { parseCtcss(ctcssColumn, it) } ?: dcs?.let { parseDcs(dcsColumn, it) }
}

fun parseLocation(lat: String?, lon: String?): GeoPoint? {
    if (lat == null && lon == null) return null
    require(lat != null && lon != null) { "lat and lon must be given together" }
    val latitude = lat.toDoubleOrNull() ?: throw IllegalArgumentException("lat '$lat' is not a number")
    val longitude = lon.toDoubleOrNull() ?: throw IllegalArgumentException("lon '$lon' is not a number")
    return GeoPoint(latitude, longitude)
}

fun parseCountry(text: String): String {
    require(COUNTRY.matches(text)) { "country '$text' is not an ISO two-letter code, such as US" }
    return text.uppercase()
}

/** A static plan, `TS1:91,3100;TS2:3172`, as (timeslot, talkgroup) pairs without repeats. */
fun parseTalkgroupPlan(text: String): List<Pair<Timeslot, Int>> =
    text.split(';').map { it.trim() }.filter { it.isNotEmpty() }.flatMap { part ->
        val match = PLAN_SLOT.matchEntire(part)
            ?: throw IllegalArgumentException("talkgroups '$part' is not a slot plan such as TS1:91,3100")
        val slot = if (match.groupValues[1] == "1") Timeslot.TS1 else Timeslot.TS2
        match.groupValues[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { number ->
            val tg = number.toIntOrNull()
            require(tg != null && tg in DmrLimits.DMR_IDS) { "talkgroup '$number' is not a number from 1 to 16777215" }
            slot to tg
        }
    }.distinct()
