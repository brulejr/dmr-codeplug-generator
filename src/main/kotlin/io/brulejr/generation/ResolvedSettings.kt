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

import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.report.ReportEntry

/**
 * A radio layer's radio-only settings resolved for each channel of its fitted codeplug (ADR-0047).
 *
 * @property values per channel id, its values with the levels resolved
 * @property defaults the values of a channel the codeplug lacks: the settings' defaults
 * @property entries the `SETTING` and `EDIT_UNUSED` report entries
 * @property specs the target's settings they were resolved against, in its order
 */
data class ResolvedSettings(
    val values: Map<String, ParameterValues>,
    val defaults: ParameterValues,
    val entries: List<ReportEntry>,
    val specs: List<ParameterSpec> = emptyList(),
) {
    /** Channel [channelId]'s values. */
    fun of(channelId: String): ParameterValues = values[channelId] ?: defaults

    /** Channel [channelId]'s values in canonical text form, by key, in the target's order; a setting without one is left out. */
    fun raw(channelId: String): Map<String, String> {
        val values = of(channelId).values
        return specs.mapNotNull { spec -> values[spec.key]?.let { spec.key to it.toString() } }.toMap()
    }

    /** Channel [channelId]'s values as people read them, by label; null when the target offers no settings. */
    fun texts(channelId: String): Map<String, String>? {
        if (specs.isEmpty()) return null
        val raw = raw(channelId)
        return specs.filter { it.key in raw }.associate { it.label to settingText(it, raw[it.key]) }
    }

    companion object {
        /** For a target that offers no settings and a layer that sets none. */
        val NONE = ResolvedSettings(emptyMap(), ParameterValues.EMPTY, emptyList())
    }
}
