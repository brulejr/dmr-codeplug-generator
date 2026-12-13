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

package io.brulejr.plugins.target.dm32uvcps

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer

/**
 * Text the DM-32UV CPS can read back: plain ASCII, no comma (the column separator), no `|`
 * (the separator of member lists) and no double quote, so no field ever needs CSV quoting.
 */
object CpsText {

    /** [text] as ASCII without separators, trimmed and cut to [max] characters when given. */
    fun clean(text: String?, max: Int? = null): String {
        val ascii = Normalizer.normalize(text.orEmpty(), Normalizer.Form.NFD)
            .replace(MARKS, "")
            .map { c -> if (c in FORBIDDEN || c.code !in PRINTABLE) ' ' else c }
            .joinToString("")
            .replace(SPACES, " ")
            .trim()
        return if (max != null && ascii.length > max) ascii.take(max).trimEnd() else ascii
    }

    /** A frequency in MHz with five decimals, as the CPS writes them: `430.01250`. */
    fun mhz(hz: Long): String = BigDecimal.valueOf(hz).movePointLeft(6).setScale(5, RoundingMode.HALF_UP).toPlainString()

    private val MARKS = Regex("\\p{M}+")
    private val SPACES = Regex("\\s+")
    private val FORBIDDEN = setOf(',', '|', '"', '\r', '\n', '\t')
    private val PRINTABLE = 0x20..0x7e
}
