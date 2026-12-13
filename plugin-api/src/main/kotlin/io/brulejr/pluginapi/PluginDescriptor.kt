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

package io.brulejr.pluginapi

import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType

/**
 * What a plugin is and does, and the parameters it takes (PLAN.md §5.5).
 *
 * @property id the plugin's module name, e.g. `target-qdmr`: lower case words joined by hyphens
 * @property terms a source's terms of use and required attribution
 */
data class PluginDescriptor(
    val id: String,
    val version: String,
    val kind: PluginKind,
    val name: String,
    val description: String,
    val parameters: List<ParameterSpec> = emptyList(),
    val terms: SourceTerms? = null,
) {
    init {
        require(ID_PATTERN.matches(id)) { "plugin id '$id' must match $ID_REGEX" }
        require(version.isNotBlank()) { "plugin '$id' needs a version" }
        require(name.isNotBlank()) { "plugin '$id' needs a name" }
        val duplicates = parameters.groupBy { it.key }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "plugin '$id' has duplicate parameter keys $duplicates" }
        require(kind in UPLOADING_KINDS || parameters.none { it.type is ParameterType.Upload }) {
            "plugin '$id': only source and target plugins take uploads"
        }
    }

    companion object {
        /** Lower case letters and digits in hyphen-separated words, starting with a letter. */
        const val ID_REGEX = "^[a-z][a-z0-9]*(-[a-z0-9]+)*$"

        private val ID_PATTERN = Regex(ID_REGEX)

        /** Sources take the file they import; targets a base file kept with the recipe (ADR-0030). */
        private val UPLOADING_KINDS = setOf(PluginKind.SOURCE, PluginKind.TARGET)
    }
}
