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

/**
 * One channel row of the codeplug editor (ADR-0045): the channel as the layer's edits leave it, or
 * as the transforms made it when the layer hides it.
 *
 * @property zoneId the id of the first zone the layout puts it in; null for none
 * @property edited the fields the layer edits
 * @property poolPath the pool page of the repeater or simplex channel it was made from, where its
 *   frequencies, color code, tones and plan are edited; null for none
 * @property added whether it exists only in this recipe, added by hand
 * @property errors per field, why the last value sent was refused; a radio-only setting's as `setting.<key>`
 * @property settings a radio layer's: the channel's own radio-only settings (ADR-0047), canonical text by key
 * @property effective a radio layer's: the channel's settings as they apply, its own or inherited, by key
 * @property region the short region (`VT`) of the repeater it was made from; null for none (ADR-0051)
 * @property callsign the callsign of the repeater it was made from; null for none
 * @property city the city of the repeater it was made from; null for none
 * @property band its band, as [io.brulejr.pluginapi.radio.Bands] names it; empty outside them
 */
data class EditorRow(
    val channel: PreviewChannel,
    val zoneId: String?,
    val zone: String?,
    val hidden: Boolean,
    val edited: Set<String>,
    val poolPath: String?,
    val added: Boolean = false,
    val errors: Map<String, String> = emptyMap(),
    val settings: Map<String, String> = emptyMap(),
    val effective: Map<String, String> = emptyMap(),
    val region: String? = null,
    val callsign: String? = null,
    val city: String? = null,
    val band: String = "",
)
