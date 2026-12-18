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
package io.brulejr.plugin

import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType

/**
 * A plugin's saved settings in one line, for a closed transform step's row (ADR-0048): each value set, by its label,
 * choices by their option's label, yes/no as yes or no, a block of lines by its count. Unset values are left out; with none set, the defaults.
 */
object ParameterSummary {
    const val DEFAULTS = "Default settings"

    fun of(specs: List<ParameterSpec>, values: Map<String, String>): String = specs
        .filter { it.type !is ParameterType.Upload }
        .mapNotNull { spec -> values[spec.key]?.takeIf { it.isNotBlank() }?.let { "${spec.label}: ${shown(spec, it)}" } }
        .joinToString(" · ")
        .ifEmpty { DEFAULTS }

    private fun shown(spec: ParameterSpec, value: String): String = when (val type = spec.type) {
        is ParameterType.Bool -> if (value == "true") "yes" else "no"
        is ParameterType.Choice -> value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString(", ") { v -> type.options.firstOrNull { it.value == v }?.label ?: v }
        is ParameterType.Distance -> "$value km"
        // A block of lines, such as rules, is counted, not shown (ADR-0049).
        is ParameterType.Text -> if (type.lines > 1) lines(value) else value
        else -> value
    }

    private fun lines(value: String): String = value.lines().count { it.isNotBlank() }.let { if (it == 1) "1 line" else "$it lines" }
}
