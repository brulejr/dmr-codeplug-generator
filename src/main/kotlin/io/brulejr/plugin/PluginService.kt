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

import io.brulejr.pluginapi.Plugin
import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind

/**
 * The registry of loaded plugins. Fails at startup if two plugins share an id, since every
 * reference to a plugin (recipes, sources, settings) is by id.
 */
class PluginService(
    plugins: List<Plugin>,
    private val datafill: PluginDatafill,
) {
    private val plugins: List<Plugin> =
        plugins.sortedWith(compareBy({ it.descriptor.kind }, { it.descriptor.id }))

    init {
        val duplicates = this.plugins.groupBy { it.descriptor.id }.filterValues { it.size > 1 }.keys
        check(duplicates.isEmpty()) { "more than one plugin has the id ${duplicates.sorted()}" }
    }

    /** Every loaded plugin's descriptor, ordered by kind and then id. */
    fun descriptors(): List<PluginDescriptor> = plugins.map { it.descriptor }

    /** How many plugins of each kind are loaded, including kinds with none. */
    fun countsByKind(): Map<PluginKind, Int> =
        PluginKind.entries.associateWith { kind -> plugins.count { it.descriptor.kind == kind } }

    /** Required plugin ids (`dmr.plugin.required`) that are not loaded. */
    fun missingRequired(): List<String> {
        val loaded = plugins.map { it.descriptor.id }.toSet()
        return datafill.required.filterNot { it in loaded }.distinct().sorted()
    }
}
