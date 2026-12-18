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
import io.brulejr.pluginapi.source.ContactSourcePlugin
import io.brulejr.pluginapi.source.SourcePlugin
import io.brulejr.pluginapi.target.TargetPlugin
import io.brulejr.pluginapi.transform.TransformPlugin
import java.time.Clock
import java.time.Instant

/**
 * The registry of loaded plugins, and the one place parameter values are checked. Fails at
 * startup if two plugins share an id, a plugin's kind does not match what it implements, or a
 * parameter's default would not pass its own rules (ADR-0016, ADR-0018).
 */
class PluginService(
    plugins: List<Plugin>,
    private val datafill: PluginDatafill,
    private val settings: PluginSettingRepository? = null,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val plugins: List<Plugin> =
        plugins.sortedWith(compareBy({ it.descriptor.kind }, { it.descriptor.id }))

    private val byId: Map<String, Plugin> = this.plugins.associateBy { it.descriptor.id }

    init {
        val duplicates = this.plugins.groupBy { it.descriptor.id }.filterValues { it.size > 1 }.keys
        check(duplicates.isEmpty()) { "more than one plugin has the id ${duplicates.sorted()}" }
        this.plugins.forEach { checkKind(it); checkDefaults(it.descriptor) }
    }

    /** The admins' switches by plugin id, read once and kept up to date by [switch]; null until first needed. */
    @Volatile
    private var switched: Map<String, PluginSetting>? = null

    private fun switched(): Map<String, PluginSetting> =
        switched ?: (settings?.settings().orEmpty().associateBy { it.pluginId }).also { switched = it }

    /** Whether [id] is on: loaded plugins are on unless an admin switched them off (ADR-0037). */
    fun isEnabled(id: String): Boolean = switched()[id]?.enabled ?: true

    /** Fails with [PluginOffException] when [id] is switched off. */
    fun requireEnabled(id: String) {
        if (!isEnabled(id)) throw PluginOffException(id, descriptor(id)?.name ?: id)
    }

    /** Every loaded plugin with its switch, for the admin Plugins page. */
    fun switches(): List<PluginSwitch> = plugins.map { plugin ->
        val id = plugin.descriptor.id
        PluginSwitch(plugin.descriptor, isEnabled(id), id in datafill.required, switched()[id])
    }

    /**
     * Switches a loaded plugin on or off. Nothing that uses it is changed: an off plugin is only
     * not offered and not run, so switching it on again restores everything.
     *
     * @throws NoSuchElementException if no plugin has that id
     * @throws IllegalArgumentException when switching off a required plugin
     */
    @Synchronized
    fun switch(id: String, enabled: Boolean, changedBy: Long?) {
        val descriptor = descriptor(id) ?: throw NoSuchElementException("no plugin '$id'")
        require(enabled || id !in datafill.required) { "${descriptor.name} is required and cannot be switched off" }
        val store = checkNotNull(settings) { "plugin switches are not stored" }
        store.save(id, enabled, changedBy, Instant.now(clock))
        switched = store.settings().associateBy { it.pluginId }
    }

    /** Every loaded plugin's descriptor, ordered by kind and then id. */
    fun descriptors(): List<PluginDescriptor> = plugins.map { it.descriptor }

    fun descriptor(id: String): PluginDescriptor? = byId[id]?.descriptor

    fun sources(): List<SourcePlugin> = plugins.filterIsInstance<SourcePlugin>()

    fun contactSources(): List<ContactSourcePlugin> = plugins.filterIsInstance<ContactSourcePlugin>()

    fun transforms(): List<TransformPlugin> = plugins.filterIsInstance<TransformPlugin>()

    fun targets(): List<TargetPlugin> = plugins.filterIsInstance<TargetPlugin>()

    /** How many plugins of each kind are loaded, including kinds with none. */
    fun countsByKind(): Map<PluginKind, Int> =
        PluginKind.entries.associateWith { kind -> plugins.count { it.descriptor.kind == kind } }

    /** Required plugin ids (`dmr.plugin.required`) that are not loaded. */
    fun missingRequired(): List<String> {
        val loaded = plugins.map { it.descriptor.id }.toSet()
        return datafill.required.filterNot { it in loaded }.distinct().sorted()
    }

    /**
     * Reads parameter values, as text, against a plugin's specs (see [ParameterParser]), then has the plugin check
     * them as a whole ([Plugin.check], ADR-0049) once each passes its own spec.
     *
     * @throws NoSuchElementException if no plugin has that id
     */
    fun parseParameters(pluginId: String, raw: Map<String, String>): ParameterResult {
        val plugin = byId[pluginId] ?: throw NoSuchElementException("no plugin '$pluginId'")
        val result = ParameterParser.parse(plugin.descriptor.parameters, raw)
        if (result !is ParameterResult.Valid) return result
        val problems = plugin.check(result.values)
        return if (problems.isEmpty()) result else ParameterResult.Invalid(problems.map { (key, message) -> ParameterError(key, message) })
    }

    private fun checkKind(plugin: Plugin) {
        val implemented = buildList {
            if (plugin is SourcePlugin) add(PluginKind.SOURCE)
            if (plugin is ContactSourcePlugin) add(PluginKind.CONTACT_SOURCE)
            if (plugin is TransformPlugin) add(PluginKind.TRANSFORM)
            if (plugin is TargetPlugin) add(PluginKind.TARGET)
        }
        val descriptor = plugin.descriptor
        check(implemented == listOf(descriptor.kind)) {
            "plugin '${descriptor.id}' is declared ${descriptor.kind} but implements ${implemented.ifEmpty { "no plugin interface" }}"
        }
    }

    private fun checkDefaults(descriptor: PluginDescriptor) {
        descriptor.parameters.filter { it.default != null }.forEach { spec ->
            val result = ParameterParser.parse(listOf(spec), mapOf(spec.key to spec.default!!))
            check(result is ParameterResult.Valid) {
                "plugin '${descriptor.id}': the default of '${spec.key}' is invalid: ${(result as ParameterResult.Invalid).errors.first().message}"
            }
        }
    }
}
