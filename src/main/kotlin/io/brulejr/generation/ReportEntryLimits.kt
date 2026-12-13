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

package io.brulejr.generation

import io.brulejr.pluginapi.report.ReportEntry

/** How many entries of one code a page lists (step 4a); the rest are counted. */
const val SHOWN_PER_CODE = 200

/** The first [limit] entries of each code, in order. */
fun shownEntries(entries: List<ReportEntry>, limit: Int = SHOWN_PER_CODE): List<ReportEntry> {
    val seen = mutableMapOf<String, Int>()
    return entries.filter { seen.merge(it.code, 1, Int::plus)!! <= limit }
}

/** How many entries of each code [shownEntries] leaves out; only codes with some left out. */
fun hiddenCounts(entries: List<ReportEntry>, limit: Int = SHOWN_PER_CODE): Map<String, Int> =
    entries.groupingBy { it.code }.eachCount().mapValues { it.value - limit }.filterValues { it > 0 }
