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

package io.brulejr.plugins.target.cpeditor

import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.Tone
import java.math.BigDecimal
import java.text.Normalizer

/** Values in the spelling of CPEditor's DB25-D `.json` codeplug (ADR-0034). */
object CpeditorText {

    /** [text] as printable ASCII, spaces folded, trimmed and cut to [max] characters when given. */
    fun clean(text: String?, max: Int? = null): String {
        val ascii = Normalizer.normalize(text.orEmpty(), Normalizer.Form.NFD)
            .replace(MARKS, "")
            .map { c -> if (c.code !in PRINTABLE) ' ' else c }
            .joinToString("")
            .replace(SPACES, " ")
            .trim()
        return if (max != null && ascii.length > max) ascii.take(max).trimEnd() else ascii
    }

    /** `OFF`, `CTCSS` or `DCS`. */
    fun toneType(tone: Tone?): String = when (tone) {
        null -> "OFF"
        is Tone.Ctcss -> "CTCSS"
        is Tone.Dcs -> "DCS"
    }

    /** `0` for none, `100.0` for CTCSS, `023` for DCS and `023I` for inverted DCS. */
    fun toneValue(tone: Tone?): String = when (tone) {
        null -> "0"
        is Tone.Ctcss -> BigDecimal.valueOf(tone.deciHz.toLong()).movePointLeft(1).setScale(1).toPlainString()
        is Tone.Dcs -> "%03d%s".format(tone.code, if (tone.inverted) "I" else "")
    }

    /** The DB25-D has two levels: min and low are `LOW`, the rest `HIGH`. */
    fun power(power: Power): String = when (power) {
        Power.MIN, Power.LOW -> "LOW"
        Power.MID, Power.HIGH, Power.MAX -> "HIGH"
    }

    private val MARKS = Regex("\\p{M}+")
    private val SPACES = Regex("\\s+")
    private val PRINTABLE = 0x20..0x7e
}
