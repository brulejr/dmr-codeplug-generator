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

import io.brulejr.pluginapi.StableIds
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.ScanList
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.Severity
import io.brulejr.recipe.CodeplugEdits

/**
 * Replays one layer of a recipe's hand edits over its codeplug (ADR-0045): the channels' fields,
 * then the hidden channels. Every change is reported at [stage], and so is every edit whose channel
 * the codeplug no longer has, which is kept for when it comes back.
 */
class CodeplugEditor(private val stage: String) {

    /** [ir] with [edits] replayed, and the report of what they did. */
    fun apply(ir: CodeplugIR, edits: CodeplugEdits): Pair<CodeplugIR, List<ReportEntry>> {
        if (edits.isEmpty()) return ir to emptyList()
        val report = mutableListOf<ReportEntry>()
        val present = ir.channels.map { it.id }.toSet()
        edits.channelIds().filterNot { it in present }.sorted().forEach { id ->
            report += ReportEntry(Severity.INFO, stage, "EDIT_UNUSED", id, "edited, but this codeplug has no such channel now; the edit is kept")
        }
        var edited = ir
        edits.channels.filterKeys { it in present }.forEach { (id, fields) -> edited = withFields(edited, id, fields, report) }
        val hidden = edits.hidden.filter { it in present }.toSet()
        if (hidden.isNotEmpty()) edited = withoutChannels(edited, hidden, report)
        return withoutEmptied(ir, edited, report) to report
    }

    private fun withFields(ir: CodeplugIR, id: String, fields: Map<String, String?>, report: MutableList<ReportEntry>): CodeplugIR {
        var channel = ir.channels.first { it.id == id }
        val subject = channel.name
        val done = mutableListOf<String>()
        fields["name"]?.let { name ->
            channel = when (val c = channel) {
                is AnalogChannel -> c.copy(name = name)
                is DigitalChannel -> c.copy(name = name)
            }
            done += "name \"$name\""
        }
        fields["power"]?.let { power ->
            val value = Power.valueOf(power.uppercase())
            channel = when (val c = channel) {
                is AnalogChannel -> c.copy(power = value)
                is DigitalChannel -> c.copy(power = value)
            }
            done += "power $power"
        }
        fields["bandwidth"]?.let { bandwidth ->
            when (val c = channel) {
                is AnalogChannel -> {
                    channel = c.copy(bandwidth = Bandwidth.valueOf(bandwidth.uppercase()))
                    done += "bandwidth $bandwidth"
                }
                is DigitalChannel ->
                    report += ReportEntry(Severity.INFO, stage, "EDIT_IGNORED", subject, "bandwidth is an FM channel's; left as it is")
            }
        }
        var edited = ir.copy(channels = ir.channels.map { if (it.id == id) channel else it })
        if (fields.containsKey("scanList")) {
            val name = fields["scanList"]
            edited = inScanList(edited, id, name)
            done += if (name == null) "in no scan list" else "in scan list \"$name\""
        }
        if (done.isNotEmpty()) report += ReportEntry(Severity.INFO, stage, "EDIT_CHANNEL", subject, done.joinToString(", "))
        return edited
    }

    /** [ir] with channel [id] scanning the list named [name] (found by name, ignoring case, or added), or none. */
    private fun inScanList(ir: CodeplugIR, id: String, name: String?): CodeplugIR {
        var lists = ir.scanLists.map { it.copy(channelIds = it.channelIds - id) }
        val target = name?.let { wanted ->
            lists.firstOrNull { it.name.equals(wanted, ignoreCase = true) }
                ?: ScanList(uniqueId(StableIds.scanList(wanted), lists.map { it.id }.toSet()), wanted, emptyList()).also { lists = lists + it }
        }
        lists = lists.map { if (it.id == target?.id) it.copy(channelIds = it.channelIds + id) else it }
        return ir.copy(scanLists = lists, channels = ir.channels.map { if (it.id == id) scanning(it, target?.id) else it })
    }

    private fun withoutChannels(ir: CodeplugIR, ids: Set<String>, report: MutableList<ReportEntry>): CodeplugIR {
        ir.channels.filter { it.id in ids }.forEach {
            report += ReportEntry(Severity.INFO, stage, "EDIT_HIDDEN", it.name, "left out of this codeplug; its repeater stays in the pool")
        }
        return ir.copy(
            channels = ir.channels.filterNot { it.id in ids },
            zones = ir.zones.map { it.copy(channelIds = it.channelIds - ids) },
            scanLists = ir.scanLists.map { it.copy(channelIds = it.channelIds - ids) },
        )
    }

    /** [edited] without the zones and scan lists the edits emptied, and no channel pointing at such a list. */
    private fun withoutEmptied(original: CodeplugIR, edited: CodeplugIR, report: MutableList<ReportEntry>): CodeplugIR {
        val hadChannels = (original.zones.filter { it.channelIds.isNotEmpty() }.map { it.id } +
            original.scanLists.filter { it.channelIds.isNotEmpty() }.map { it.id }).toSet()
        val zones = edited.zones.filter { it.channelIds.isEmpty() && it.id in hadChannels }
        val lists = edited.scanLists.filter { it.channelIds.isEmpty() && (it.id in hadChannels || original.scanLists.none { o -> o.id == it.id }) }
        if (zones.isEmpty() && lists.isEmpty()) return edited
        (zones.map { "zone" to it.name } + lists.map { "scan list" to it.name }).forEach { (kind, name) ->
            report += ReportEntry(Severity.INFO, stage, "EDIT_EMPTIED", name, "$kind left out, as the edits took all its channels")
        }
        val zoneIds = zones.map { it.id }.toSet()
        val listIds = lists.map { it.id }.toSet()
        return edited.copy(
            zones = edited.zones.filterNot { it.id in zoneIds },
            scanLists = edited.scanLists.filterNot { it.id in listIds },
            channels = edited.channels.map { if (it.scanListId in listIds) scanning(it, null) else it },
        )
    }

    private fun scanning(channel: Channel, listId: String?): Channel = when (channel) {
        is AnalogChannel -> channel.copy(scanListId = listId)
        is DigitalChannel -> channel.copy(scanListId = listId)
    }

    private fun uniqueId(id: String, taken: Set<String>): String =
        generateSequence(1) { it + 1 }.map { if (it == 1) id else "$id-$it" }.first { it !in taken }

    companion object {
        /** The report stage of [layer]'s edits: `edit:common`, or `edit:<plugin>/<profile>`. */
        fun stage(layer: String): String = "edit:$layer"
    }
}
