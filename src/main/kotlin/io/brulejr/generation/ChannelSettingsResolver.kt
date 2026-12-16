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

import io.brulejr.plugin.ParameterParser
import io.brulejr.plugin.ParameterResult
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.Severity
import io.brulejr.recipe.CodeplugEdits

/**
 * Resolves a radio layer's radio-only settings (ADR-0047) over its fitted codeplug: for each channel,
 * its own value, else its first zone's, else the radio's, else the setting's default. A value whose
 * key the target no longer offers, that no longer passes its check, or whose channel or zone the
 * codeplug lacks is left out and reported `EDIT_UNUSED`; the edit itself is kept. Every value used
 * is reported `SETTING`, once per setting, level and value, at [stage].
 *
 * @param specs the target's settings for the radio's profile
 */
class ChannelSettingsResolver(private val specs: List<ParameterSpec>, private val stage: String) {

    fun resolve(ir: CodeplugIR, edits: CodeplugEdits): ResolvedSettings {
        if (specs.isEmpty() && !edits.hasSettings()) return ResolvedSettings.NONE
        val entries = mutableListOf<ReportEntry>()
        val defaults = specs.mapNotNull { spec -> spec.default?.let { spec.key to it } }.toMap()
        val radio = usable(edits.radioSettings, "radio", entries)
        val zoneNames = ir.zones.associate { it.id to it.name }
        val zones = edits.zoneSettings.toSortedMap().mapNotNull { (zoneId, values) ->
            if (zoneId !in zoneNames) {
                entries += unused(zoneId, "zone settings kept, but this codeplug has no such zone now")
                null
            } else {
                zoneId to usable(values, "zone ${zoneNames.getValue(zoneId)}", entries)
            }
        }.toMap()
        val channelNames = ir.channels.associate { it.id to it.name }
        val channels = edits.settings.toSortedMap().mapNotNull { (channelId, values) ->
            if (channelId !in channelNames) {
                entries += unused(channelId, "channel settings kept, but this codeplug has no such channel now")
                null
            } else {
                channelId to usable(values, channelNames.getValue(channelId), entries)
            }
        }.toMap()
        val firstZone = mutableMapOf<String, String>()
        ir.zones.forEach { zone -> zone.channelIds.forEach { firstZone.putIfAbsent(it, zone.id) } }

        // Per setting, level and value, how many channels took it: one report entry each.
        val used = linkedMapOf<Triple<String, String, String>, Int>()
        val values = ir.channels.associate { channel ->
            val zoneId = firstZone[channel.id]
            val levels = listOf(
                "" to radio,
                " of zone ${zoneId?.let { zoneNames[it] }}" to zoneId?.let { zones[it] }.orEmpty(),
                ", set per channel" to channels[channel.id].orEmpty(),
            )
            val raw = defaults.toMutableMap()
            for ((_, set) in levels) raw += set
            for (spec in specs) {
                val (level, set) = levels.lastOrNull { spec.key in it.second } ?: continue
                val tally = Triple(spec.key, level, set.getValue(spec.key))
                used[tally] = (used[tally] ?: 0) + 1
            }
            channel.id to parsed(raw)
        }
        used.forEach { (setting, count) ->
            val (key, level, value) = setting
            entries += ReportEntry(Severity.INFO, stage, "SETTING", key, "${shown(key, value)} for ${plural(count)}$level")
        }
        return ResolvedSettings(values, parsed(defaults), entries)
    }

    private fun parsed(raw: Map<String, String>): ParameterValues = when (val result = ParameterParser.parse(specs, raw)) {
        is ParameterResult.Valid -> result.values
        is ParameterResult.Invalid -> error("checked settings failed to parse: ${result.errors}")
    }
    /** [values] without the keys the target doesn't offer or whose value no longer passes, each reported. */
    private fun usable(values: Map<String, String?>, where: String, entries: MutableList<ReportEntry>): Map<String, String> =
        values.filterValues { it != null }.mapValues { it.value!! }.filter { (key, value) ->
            val problem = problem(key, value)
            if (problem != null) entries += unused(key, "setting of $where kept, but $problem")
            problem == null
        }

    private fun problem(key: String, value: String): String? {
        val spec = specs.firstOrNull { it.key == key } ?: return "this radio has no such setting now"
        val parsed = ParameterParser.parse(listOf(spec.copy(required = false, default = null)), mapOf(key to value))
        return (parsed as? ParameterResult.Invalid)?.errors?.first()?.let { "\"$value\" ${it.message}" }
    }

    private fun unused(subject: String, detail: String) = ReportEntry(Severity.INFO, stage, "EDIT_UNUSED", subject, detail)

    private fun shown(key: String, value: String): String {
        val spec = specs.first { it.key == key }
        val text = when (val type = spec.type) {
            ParameterType.Bool -> if (value == "true") "on" else "off"
            is ParameterType.Choice -> type.options.firstOrNull { it.value == value }?.label ?: value
            else -> value
        }
        return "${spec.label}: $text"
    }

    private fun plural(count: Int) = if (count == 1) "1 channel" else "$count channels"

    companion object {
        /**
         * [values] for one level, checked against [specs]: each in its canonical form (`true`/`false`,
         * a plain number, a choice's value), a null kept as a clear.
         *
         * @throws CodeplugEditException naming each key refused
         */
        fun check(specs: List<ParameterSpec>, values: Map<String, String?>): Map<String, String?> {
            val errors = linkedMapOf<String, String>()
            val checked = values.mapValues { (key, value) ->
                val spec = specs.firstOrNull { it.key == key }
                when {
                    spec == null -> { errors[key] = "is not a setting of this radio"; null }
                    value == null -> null
                    value.isBlank() -> { errors[key] = "is blank: send null to clear it"; null }
                    else -> when (val parsed = ParameterParser.parse(listOf(spec.copy(required = false, default = null)), mapOf(key to value))) {
                        is ParameterResult.Valid -> parsed.values.values[key].toString()
                        is ParameterResult.Invalid -> { errors[key] = parsed.errors.first().message; null }
                    }
                }
            }
            if (errors.isNotEmpty()) throw CodeplugEditException(errors)
            return checked
        }
    }
}
