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

/**
 * What a recipe selects from a user's pool (ADR-0011, ADR-0024). Retired and hidden records
 * are never selected.
 *
 * @property sourceIds records any of these sources report; empty means every source
 * @property includeManual also the records the user added by hand
 * @property country only repeaters in this country, an ISO 3166-1 code (ADR-0027); null means any
 * @property regions only repeaters in one of these regions, normalized (ADR-0027); empty means any
 * @property includeSimplex also simplex channels; they have no place, so the area does not apply
 */
data class CandidateQuery(
    val sourceIds: List<Long> = emptyList(),
    val includeManual: Boolean = true,
    val country: String? = null,
    val regions: List<String> = emptyList(),
    val includeSimplex: Boolean = true,
    /** Networks DMR repeaters must be on (normalized names); empty keeps all. FM-only repeaters have none and stay. */
    val networks: List<String> = emptyList(),
    /** `DMR` and `FM`: the channel modes to make, for repeaters and simplex alike; empty keeps both. */
    val modes: Set<String> = emptySet(),
)
