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

package io.brulejr.plugins.target.anytonecps

import io.brulejr.pluginapi.radio.Tone
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer

/**
 * Text in the form of the AnyTone CPS's own export (ADR-0033): ASCII, every field in double
 * quotes, rows ending in CRLF. Names lose `,`, `|` (the member separator) and `"`.
 */
object AnytoneText {

    /** [text] as printable ASCII without separators, trimmed and cut to [max] characters when given. */
    fun clean(text: String?, max: Int? = null): String {
        val ascii = Normalizer.normalize(text.orEmpty(), Normalizer.Form.NFD)
            .replace(MARKS, "")
            .map { c -> if (c in FORBIDDEN || c.code !in PRINTABLE) ' ' else c }
            .joinToString("")
            .replace(SPACES, " ")
            .trim()
        return if (max != null && ascii.length > max) ascii.take(max).trimEnd() else ascii
    }

    /** One CSV row: every field quoted, CRLF at the end. */
    fun row(fields: List<String>): String = fields.joinToString(",", postfix = "\r\n") { "\"" + it.replace("\"", "\"\"") + "\"" }

    /** A frequency in MHz with five decimals, as the CPS writes them: `448.57500`. */
    fun mhz(hz: Long): String = BigDecimal.valueOf(hz).movePointLeft(6).setScale(5, RoundingMode.HALF_UP).toPlainString()

    /** A CTCSS or DCS tone as the CPS spells it: `88.5`, `D023N`, `D023I`, or `Off` for none. */
    fun tone(tone: Tone?): String = when (tone) {
        null -> "Off"
        is Tone.Ctcss -> BigDecimal.valueOf(tone.deciHz.toLong()).movePointLeft(1).setScale(1).toPlainString()
        is Tone.Dcs -> "D%03d%s".format(tone.code, if (tone.inverted) "I" else "N")
    }

    private val MARKS = Regex("\\p{M}+")
    private val SPACES = Regex("\\s+")
    private val FORBIDDEN = setOf(',', '|', '"', '\r', '\n', '\t')
    private val PRINTABLE = 0x20..0x7e
}
