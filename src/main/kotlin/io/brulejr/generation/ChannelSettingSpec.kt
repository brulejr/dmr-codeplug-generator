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

import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType

/**
 * One radio-only setting a radio offers (ADR-0047), as the API lists it.
 *
 * @property type `bool`, `integer`, `choice` or another parameter kind
 * @property options a choice's options, in order; null for other types
 * @property min an integer's lowest value, where it has one
 * @property max an integer's highest value, where it has one
 * @property default the value without one set: what the writer writes; null where the writer keeps
 *   the common value (as `power` does)
 */
data class ChannelSettingSpec(
    val key: String,
    val label: String,
    val type: String,
    val options: List<ParameterOption>? = null,
    val min: Long? = null,
    val max: Long? = null,
    val default: String? = null,
    val help: String? = null,
) {
    companion object {
        fun of(spec: ParameterSpec): ChannelSettingSpec {
            val type = spec.type
            return ChannelSettingSpec(
                key = spec.key,
                label = spec.label,
                type = type.kind,
                options = (type as? ParameterType.Choice)?.options,
                min = (type as? ParameterType.Integer)?.min,
                max = (type as? ParameterType.Integer)?.max,
                default = spec.default,
                help = spec.help,
            )
        }
    }
}
