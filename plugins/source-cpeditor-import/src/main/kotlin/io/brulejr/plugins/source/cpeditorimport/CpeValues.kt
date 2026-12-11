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

package io.brulejr.plugins.source.cpeditorimport

import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import java.math.BigDecimal

// Reading CPEditor's field values, shared by the JSON and the CSV reader.

private val DCS = Regex("^D?([0-7]{3})([NI]?)$", RegexOption.IGNORE_CASE)

/** A frequency in Hz, as CPEditor writes it (`448575000`). */
fun cpeHertz(field: String, text: String?): Long {
    val value = text?.trim()?.toLongOrNull() ?: throw IllegalArgumentException("$field '${text.orEmpty()}' is not a frequency in Hz")
    require(value > 0) { "$field must be positive" }
    return value
}

/** `DIGITAL` or `ANALOG`. */
fun cpeDigital(text: String?): Boolean = when (text?.trim()?.uppercase()) {
    "DIGITAL" -> true
    "ANALOG" -> false
    else -> throw IllegalArgumentException("channel type '${text.orEmpty()}' is neither DIGITAL nor ANALOG")
}

/** `TS1` or `TS2`. */
fun cpeTimeslot(text: String?): Timeslot? = when (text?.trim()?.uppercase()) {
    "TS1", "1" -> Timeslot.TS1
    "TS2", "2" -> Timeslot.TS2
    else -> null
}

/** A color code, 0 to 15. */
fun cpeColorCode(text: String?): Int? = text?.trim()?.toIntOrNull()?.takeIf { it in 0..15 }

/**
 * A tone from its type (`OFF`, `CTCSS`, `DCS`) and value (`110.9`, `343`, `343N`). DCS without
 * a polarity is normal.
 */
fun cpeTone(type: String?, value: String?): Tone? {
    val text = value?.trim().orEmpty()
    return when (type?.trim()?.uppercase()) {
        null, "", "OFF", "NONE" -> null
        "CTCSS" -> Tone.Ctcss(
            runCatching { BigDecimal(text).movePointRight(1).intValueExact() }
                .getOrElse { throw IllegalArgumentException("CTCSS tone '$text' is not a frequency such as 100.0") },
        )
        "DCS" -> {
            val match = DCS.matchEntire(text) ?: throw IllegalArgumentException("DCS code '$text' is not an octal code such as 023")
            Tone.Dcs(match.groupValues[1].toInt(), match.groupValues[2].equals("I", ignoreCase = true))
        }
        else -> throw IllegalArgumentException("tone type '$type' is not OFF, CTCSS or DCS")
    }
}

/** A contact field that names no contact. */
fun cpeNoContact(text: String?): Boolean = text.isNullOrBlank() || text.trim().equals("OFF", ignoreCase = true) || text.trim().equals("None", ignoreCase = true)
