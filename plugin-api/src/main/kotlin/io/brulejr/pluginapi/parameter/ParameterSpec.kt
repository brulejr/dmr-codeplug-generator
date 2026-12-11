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

package io.brulejr.pluginapi.parameter

/**
 * One parameter a plugin takes, from which the UI renders a form field and the `plugin`
 * feature checks values.
 *
 * @property key camelCase name, e.g. `radiusKm`
 * @property default the value used when none is given, in the same text form as a value
 */
data class ParameterSpec(
    val key: String,
    val label: String,
    val type: ParameterType,
    val required: Boolean = false,
    val default: String? = null,
    val help: String? = null,
) {
    init {
        require(KEY.matches(key)) { "parameter key '$key' must be camelCase letters and digits" }
        require(label.isNotBlank()) { "parameter '$key' needs a label" }
        require(!(type is ParameterType.Bool && required)) { "parameter '$key': a yes/no parameter cannot be required" }
        require(!(type is ParameterType.Upload && default != null)) { "parameter '$key': an upload cannot have a default" }
    }

    private companion object {
        val KEY = Regex("^[a-z][A-Za-z0-9]*$")
    }
}
