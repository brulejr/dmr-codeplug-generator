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

package io.brulejr.catalog

import io.brulejr.pluginapi.place.Places
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.source.RepeaterStatus
import java.math.BigDecimal

// The fields a user can edit in the pool, and how their values are read and written (ADR-0022).
// Edited values are kept as text: tones as codes (C1109, D023N), numbers in plain form.

/** Repeater fields a user can edit, in form order. */
val REPEATER_EDITABLE: List<String> =
    listOf("callsign", "name", "colorCode", "txTone", "rxTone", "lat", "lon", "city", "region", "country", "network", "status")

/** Simplex channel fields a user can edit, in form order. */
val SIMPLEX_EDITABLE: List<String> = listOf("name", "colorCode", "txTone", "rxTone")

/** Labels for the editable fields, for forms and messages. */
val FIELD_LABELS: Map<String, String> = mapOf(
    "callsign" to "Callsign", "name" to "Name", "colorCode" to "Color code", "txTone" to "TX tone", "rxTone" to "RX tone",
    "lat" to "Latitude", "lon" to "Longitude", "city" to "City", "region" to "Region", "country" to "Country",
    "network" to "Network", "status" to "Status", "plan" to "Talkgroup plan",
)

/** A repeater field's value as stored text. */
fun RepeaterFields.valueOf(field: String): String? = when (field) {
    "callsign" -> callsign
    "name" -> name
    "colorCode" -> colorCode?.toString()
    "rxTone" -> rxTone
    "txTone" -> txTone
    "lat" -> lat?.toString()
    "lon" -> lon?.toString()
    "city" -> city
    "region" -> region
    "country" -> country
    "network" -> network
    "status" -> status
    else -> throw IllegalArgumentException("'$field' is not an editable repeater field")
}

/** These values with [edits] laid over them; a key with a null value clears the field. */
fun RepeaterFields.withEdits(edits: Map<String, String?>): RepeaterFields {
    fun pick(field: String): String? = if (edits.containsKey(field)) edits[field] else valueOf(field)
    return copy(
        callsign = pick("callsign"),
        name = pick("name") ?: name,
        colorCode = pick("colorCode")?.toInt(),
        rxTone = pick("rxTone"),
        txTone = pick("txTone"),
        lat = pick("lat")?.toDouble(),
        lon = pick("lon")?.toDouble(),
        city = pick("city"),
        region = pick("region"),
        country = pick("country"),
        network = pick("network"),
        status = pick("status") ?: status,
    )
}

fun SimplexFields.valueOf(field: String): String? = when (field) {
    "name" -> name
    "colorCode" -> colorCode?.toString()
    "rxTone" -> rxTone
    "txTone" -> txTone
    else -> throw IllegalArgumentException("'$field' is not an editable simplex field")
}

fun SimplexFields.withEdits(edits: Map<String, String?>): SimplexFields {
    fun pick(field: String): String? = if (edits.containsKey(field)) edits[field] else valueOf(field)
    return copy(name = pick("name") ?: name, colorCode = pick("colorCode")?.toInt(), rxTone = pick("rxTone"), txTone = pick("txTone"))
}

/**
 * Reads what the user typed for [field] into its stored text; blank is no value. Throws
 * [IllegalArgumentException] with a message that follows the field's label.
 */
fun normalizeField(field: String, raw: String?): String? {
    val text = raw?.trim()?.ifEmpty { null }
    if (text == null) {
        require(field != "name") { "is required" }
        return null
    }
    fun atMost(max: Int) = text.also { require(it.length <= max) { "must be at most $max characters" } }
    return when (field) {
        "callsign" -> text.uppercase().also { require(CALLSIGN.matches(it)) { "must be 3 to 10 letters and digits, with a digit" } }
        "name" -> atMost(200)
        "colorCode" -> (text.toIntOrNull()?.takeIf { it in 0..15 } ?: throw IllegalArgumentException("must be a number from 0 to 15")).toString()
        "rxTone", "txTone" -> parseToneInput(text).text
        "lat" -> coordinate(text, 90.0)
        "lon" -> coordinate(text, 180.0)
        "city", "region" -> atMost(200)
        "country" -> Places.country(text)!!.also { require(COUNTRY.matches(it)) { "must be a country code or name, such as US or United States" } }
        "network" -> Places.network(atMost(100))
        "status" -> text.uppercase().replace(' ', '_').also { s ->
            require(RepeaterStatus.entries.any { it.name == s }) { "must be on air, off air, testing or unknown" }
        }
        else -> throw IllegalArgumentException("is not a field you can edit")
    }
}

/**
 * A tone as people write it: `110.9` or `C1109` for CTCSS; `023`, `D023`, `D023N` or `D023I`
 * for DCS (a plain number is CTCSS unless it starts with 0).
 */
fun parseToneInput(text: String): Tone {
    val t = text.trim().uppercase().removeSuffix("HZ").trim()
    try {
        DCS_INPUT.matchEntire(t)?.takeIf { t.startsWith("D") || t.startsWith("0") || it.groupValues[2].isNotEmpty() }?.let {
            return Tone.Dcs(it.groupValues[1].toInt(), it.groupValues[2] == "I")
        }
        if (CTCSS_INPUT.matches(t)) return Tone.Ctcss(BigDecimal(t).movePointRight(1).intValueExact())
        return Tone.parse(t)
    } catch (e: ArithmeticException) {
        throw IllegalArgumentException("must be a tone such as 110.9 or D023N")
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException(if (e.message?.startsWith("'") == true) "must be a tone such as 110.9 or D023N" else e.message)
    }
}

/** A tone code as people read it: CTCSS in hertz (`110.9`), DCS as its code (`D023N`). */
fun toneLabel(code: String?): String? =
    if (code != null && code.startsWith("C")) BigDecimal(code.drop(1)).movePointLeft(1).toPlainString() else code

/** Megahertz as typed (`448.575`) in hertz. */
fun parseMhz(text: String?): Long {
    val t = text?.trim()?.ifEmpty { null } ?: throw IllegalArgumentException("is required")
    val hz = try {
        BigDecimal(t).movePointRight(6).longValueExact()
    } catch (e: NumberFormatException) {
        throw IllegalArgumentException("must be in MHz, such as 448.575")
    } catch (e: ArithmeticException) {
        throw IllegalArgumentException("must be a whole number of hertz")
    }
    require(hz in 1_000_000..10_000_000_000) { "must be from 1 to 10000 MHz" }
    return hz
}

private fun coordinate(text: String, limit: Double): String {
    val value = text.toDoubleOrNull()?.takeIf { it in -limit..limit }
        ?: throw IllegalArgumentException("must be a number from -${limit.toInt()} to ${limit.toInt()}")
    return value.toString()
}

private val CALLSIGN = Regex("^(?=.*[0-9])[A-Z0-9]{3,10}$")
private val COUNTRY = Regex("^[A-Z]{2}$")
private val CTCSS_INPUT = Regex("^[0-9]{2,3}(\\.[0-9])?$")
private val DCS_INPUT = Regex("^D?([0-7]{3})([NI]?)$")
