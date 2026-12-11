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

// Field precedence and conflicts across sources (PLAN.md §6.2, ADR-0019).

/**
 * The records a pool row's values come from, best first: active records only, unless all are
 * retired; then by source priority, higher first, and the most recently seen first.
 */
fun <T> precedence(records: List<Provenance<T>>): List<Provenance<T>> =
    records.filter { it.active }.ifEmpty { records }
        .sortedWith(compareByDescending<Provenance<T>> { it.priority }.thenByDescending { it.lastSeenAt })

/** Fields on which active records disagree, ignoring records that do not give a value. */
fun <T> conflicts(records: List<Provenance<T>>, compared: Map<String, (T) -> Any?>): List<FieldConflict> {
    val active = precedence(records).filter { it.active }
    return compared.mapNotNull { (field, get) ->
        val byValue = active.mapNotNull { r -> get(r.fields)?.let { it.toString() to r.sourceName } }
            .groupBy({ it.first }, { it.second })
        if (byValue.size > 1) FieldConflict(field, byValue.map { (value, sources) -> value to sources }) else null
    }
}
