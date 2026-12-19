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
 * The amateur band a frequency falls in, as hams name it; empty outside the bands radios here cover. The transforms
 * name zones and scan lists by it, and the codeplug editor filters by it (ADR-0051).
 */
object Bands {
    /** The bands [of] names, from the lowest. */
    val ALL: List<String> = listOf("6m", "VHF", "1.25m", "UHF", "33cm")

    fun of(hz: Long): String = when (hz) {
        in 50_000_000L..54_000_000L -> "6m"
        in 136_000_000L..174_000_000L -> "VHF"
        in 219_000_000L..225_000_000L -> "1.25m"
        in 400_000_000L..520_000_000L -> "UHF"
        in 902_000_000L..928_000_000L -> "33cm"
        else -> ""
    }
}
