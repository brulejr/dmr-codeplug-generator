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
 * Reads the fields `plugin/parameterFields.kte` renders back into parameter text (ADR-0018):
 * each field is named [PREFIX] plus the parameter's key. Several values (the boxes of a
 * multiple choice) are joined with commas; a yes/no field is a box plus a hidden `false`, so an
 * unticked box still says no.
 */
object ParameterForm {

    const val PREFIX = "param."

    fun read(specs: List<ParameterSpec>, request: Map<String, Array<String>>): Map<String, String> =
        specs.associate { spec ->
            val values = request[PREFIX + spec.key].orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
            spec.key to when (spec.type) {
                ParameterType.Bool -> when {
                    "true" in values -> "true"
                    values.isEmpty() -> ""
                    else -> "false"
                }
                else -> values.joinToString(",")
            }
        }
}
