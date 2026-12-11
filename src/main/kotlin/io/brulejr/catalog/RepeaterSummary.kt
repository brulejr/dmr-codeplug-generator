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

/** A row of the pool browser's repeater list. [sources] counts the sources still reporting it. */
data class RepeaterSummary(
    val id: Long,
    val callsign: String?,
    val name: String,
    val rxHz: Long,
    val txHz: Long,
    val mode: String,
    val colorCode: Int?,
    val city: String?,
    val region: String?,
    val country: String?,
    val network: String?,
    val owned: Boolean,
    val retired: Boolean,
    val sources: Int,
    val edited: Boolean = false,
    val hidden: Boolean = false,
    val manual: Boolean = false,
) {
    val rxMhz: String get() = formatMhz(rxHz)
    val txMhz: String get() = formatMhz(txHz)
}
