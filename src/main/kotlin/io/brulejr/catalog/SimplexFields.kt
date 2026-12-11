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

import io.brulejr.pluginapi.source.SourceSimplex

/** A simplex channel's values as one source reports them, or merged. */
data class SimplexFields(
    val name: String,
    val freqHz: Long,
    val mode: String,
    val colorCode: Int? = null,
    val rxTone: String? = null,
    val txTone: String? = null,
) {
    companion object {
        fun of(s: SourceSimplex) = SimplexFields(
            name = s.name,
            freqHz = s.freqHz,
            mode = s.mode.name,
            colorCode = s.colorCode,
            rxTone = s.rxTone?.text,
            txTone = s.txTone?.text,
        )

        val COMPARED: Map<String, (SimplexFields) -> Any?> = linkedMapOf(
            "colorCode" to { it.colorCode },
            "rxTone" to { it.rxTone },
            "txTone" to { it.txTone },
        )

        fun merge(ordered: List<SimplexFields>): SimplexFields {
            fun <V> pick(get: (SimplexFields) -> V?): V? = ordered.firstNotNullOfOrNull(get)
            return ordered.first().copy(colorCode = pick { it.colorCode }, rxTone = pick { it.rxTone }, txTone = pick { it.txTone })
        }
    }
}
