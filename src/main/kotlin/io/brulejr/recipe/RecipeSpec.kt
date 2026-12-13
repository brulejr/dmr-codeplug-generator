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

package io.brulejr.recipe

import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power

/**
 * A recipe's spec, stored as JSONB (ADR-0009, ADR-0011). `expansion` holds the expansion
 * options (ADR-0029), `power` and `bandwidth`. `transforms` is the chain run on every generation.
 * `contacts` chooses the DMR contacts streamed into the output (ADR-0025).
 */
data class RecipeSpec(
    val selection: RecipeSelection = RecipeSelection(),
    val expansion: Map<String, String> = emptyMap(),
    val transforms: List<TransformStep> = emptyList(),
    val contacts: RecipeContacts = RecipeContacts(),
    /** Each target's own settings (ADR-0030), keyed by `plugin/profile`; uploaded files are kept apart. */
    val targetSettings: Map<String, Map<String, String>> = emptyMap(),
) {
    /** The transmit power of every channel (`expansion.power`), high unless set. */
    fun power(): Power = expansion[POWER]?.let { value -> POWERS.firstOrNull { it.name == value } } ?: Power.HIGH

    /** The bandwidth of FM channels (`expansion.bandwidth`), wide unless set. */
    fun bandwidth(): Bandwidth = expansion[BANDWIDTH]?.let { value -> Bandwidth.entries.firstOrNull { it.name == value } } ?: Bandwidth.WIDE

    companion object {
        const val VERSION = 1
        const val POWER = "power"
        const val BANDWIDTH = "bandwidth"

        /** The powers a recipe offers (ADR-0029); radios map them to their own levels. */
        val POWERS = listOf(Power.HIGH, Power.MID, Power.LOW)
    }
}
