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

package io.brulejr.pluginapi.candidate

import io.brulejr.pluginapi.StableIds
import io.brulejr.pluginapi.radio.DmrLimits
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Tone

/** A selected simplex channel. */
data class CandidateSimplex(
    val poolId: Long,
    val name: String,
    val freqHz: Long,
    val mode: SimplexMode,
    val colorCode: Int? = null,
    val rxTone: Tone? = null,
    val txTone: Tone? = null,
    override val sourceIds: List<Long> = emptyList(),
) : Candidate {
    init {
        require(freqHz > 0) { "simplex channel $name needs a positive frequency" }
        require(mode == SimplexMode.FM || colorCode in DmrLimits.COLOR_CODES) { "DMR simplex channel $name needs a color code 0 to 15" }
    }

    override val id: String get() = StableIds.simplexCandidate(poolId)
}
