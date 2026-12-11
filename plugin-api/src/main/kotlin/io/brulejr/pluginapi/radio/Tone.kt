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

package io.brulejr.pluginapi.radio

/**
 * A CTCSS or DCS tone (PLAN.md §4.1). [text] is the canonical form stored in the database
 * (ADR-0012): `C1000` for CTCSS 100.0 Hz, `D023N` or `D023I` for DCS 023 normal or inverted.
 */
sealed interface Tone {
    val text: String

    /** @property deciHz tenths of a hertz, 670 (67.0 Hz) to 2541 (254.1 Hz) */
    data class Ctcss(val deciHz: Int) : Tone {
        init {
            require(deciHz in CTCSS_RANGE) { "CTCSS tone ${deciHz / 10.0} Hz is outside 67.0 to 254.1 Hz" }
        }

        override val text: String get() = "C$deciHz"
    }

    /** @property code the octal code written as decimal digits, e.g. 23 for D023 */
    data class Dcs(val code: Int, val inverted: Boolean = false) : Tone {
        init {
            require(code in 1..777 && code.toString().all { it in '0'..'7' }) { "DCS code $code is not an octal code from 001 to 777" }
        }

        override val text: String get() = "D%03d%s".format(code, if (inverted) "I" else "N")
    }

    companion object {
        private val CTCSS_RANGE = 670..2541
        private val CTCSS = Regex("^C(\\d{3,4})$")
        private val DCS = Regex("^D([0-7]{3})([NI])$")

        /** Reads the canonical text form; see [text]. */
        fun parse(text: String): Tone {
            CTCSS.matchEntire(text)?.let { return Ctcss(it.groupValues[1].toInt()) }
            DCS.matchEntire(text)?.let { return Dcs(it.groupValues[1].toInt(), it.groupValues[2] == "I") }
            throw IllegalArgumentException("'$text' is not a tone code such as C1000, D023N or D023I")
        }
    }
}
