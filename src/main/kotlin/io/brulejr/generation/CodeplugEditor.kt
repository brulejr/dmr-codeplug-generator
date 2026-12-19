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
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.Severity
import io.brulejr.recipe.AddedChannel
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.recipe.LayoutScanList
import io.brulejr.recipe.LayoutZone
import java.math.BigDecimal

/**
 * Replays one layer of a recipe's hand edits over its codeplug (ADR-0045): the added channels, then
 * the channels' fields, then the hidden channels, then the zone layout, then the scan list layout (ADR-0050). Every change is reported at [stage], and so is
 * every edit whose channel the codeplug no longer has, which is kept for when it comes back.
 */
class CodeplugEditor(private val stage: String) {

    /** [ir] with [edits] replayed, and the report of what they did. */
    fun apply(ir: CodeplugIR, edits: CodeplugEdits): Pair<CodeplugIR, List<ReportEntry>> {
        if (edits.isEmpty()) return ir to emptyList()
        val report = mutableListOf<ReportEntry>()
        val base = base(ir, edits, report)
        val present = base.channels.map { it.id }.toSet()
        edits.channelIds().filterNot { it in present }.sorted().forEach { id ->
            report += ReportEntry(Severity.INFO, stage, "EDIT_UNUSED", id, "edited, but this codeplug has no such channel now; the edit is kept")
        }
        val fielded = withFields(base, edits, report)
        var edited = fielded
        val hidden = edits.hidden.filter { it in present }.toSet()
        if (hidden.isNotEmpty()) edited = withoutChannels(edited, hidden, report)
        val lists = edits.scanLists == null
        // Laid-out zones left empty are kept: the owner made them.
        edited = if (edits.zones == null) withoutEmptied(base, edited, report, zones = true, lists = lists)
        else withoutEmptied(base, withLayout(base, edited, layout(base, edits), report), report, zones = false, lists = lists)
        if (edits.scanLists != null) edited = withScanLayout(base, edited, laidOutScanLists(fielded, edits), report)
        return edited to report
    }

    /**
     * The scan lists [edits] give [transformed] (the codeplug the edits apply to, before its added channels), every
     * channel of it counted, hidden ones too: the edited layout, or the lists the transforms and the channels' scan
     * list edits give (ADR-0050).
     */
    fun scanLayout(transformed: CodeplugIR, edits: CodeplugEdits): ScanListLayout {
        val base = base(transformed, edits)
        return laidOutScanLists(withFields(base, edits, mutableListOf()), edits)
    }

    /** [base] with the channels' field edits, a scan list edit ignored where a scan list layout places channels. */
    private fun withFields(base: CodeplugIR, edits: CodeplugEdits, report: MutableList<ReportEntry>): CodeplugIR {
        val present = base.channels.map { it.id }.toSet()
        var edited = base
        edits.channels.filterKeys { it in present }.forEach { (id, fields) ->
            edited = withFields(edited, id, if (edits.scanLists == null) fields else fields - CodeplugEdits.SCAN_LIST, report)
        }
        return edited
    }

    /** [edited] with the scan lists of [layout], reporting the channels it placed and the lists it leaves out. */
    private fun withScanLayout(original: CodeplugIR, edited: CodeplugIR, layout: ScanListLayout, report: MutableList<ReportEntry>): CodeplugIR {
        val present = edited.channels.map { it.id }.toSet()
        val names = original.channels.associate { it.id to it.name }
        layout.added.filterKeys { it in present }.forEach { (id, list) ->
            val detail = if (list == null) "not in the edited scan lists; scanned in no list" else "not in the edited scan lists; put in scan list \"$list\""
            report += ReportEntry(Severity.WARN, stage, "EDIT_NEW_CHANNEL", names[id] ?: id, detail)
        }
        report += ReportEntry(Severity.INFO, stage, "EDIT_SCAN_LISTS", "${layout.lists.size} scan lists", "scan lists and their channels laid out by hand")
        val laid = layout.lists.map { ScanList(it.id, it.name, it.channelIds.filter { id -> id in present }) }
        // A list left empty is kept in the layout, but an empty scan list does nothing in a radio.
        laid.filter { it.channelIds.isEmpty() }.forEach {
            report += ReportEntry(Severity.INFO, stage, "EDIT_EMPTIED", it.name, "scan list left out, as it holds no channels")
        }
        val lists = laid.filter { it.channelIds.isNotEmpty() }
        val first = HashMap<String, String>()
        lists.forEach { list -> list.channelIds.forEach { first.putIfAbsent(it, list.id) } }
        return edited.copy(scanLists = lists, channels = edited.channels.map { scanning(it, first[it.id]) })
    }

    /**
     * [ir] with the layer's added channels in it, the codeplug its other edits apply to. Without a
     * zone layout, each added channel goes last in the zone it was added to, in `New` when that zone
     * is gone, or in no zone; with one, the layout places it. A DMR one's talkgroup is added to the
     * contacts when the codeplug lacks it.
     */
    fun base(ir: CodeplugIR, edits: CodeplugEdits, report: MutableList<ReportEntry> = mutableListOf()): CodeplugIR {
        if (edits.added.isEmpty()) return ir
        var result = ir
        edits.added.forEach { added ->
            val channel = channel(added)
            var talkgroups = result.talkgroups
            if (channel is DigitalChannel && talkgroups.none { it.id == channel.txTalkgroupId }) {
                val number = added.fields.getValue("talkgroup")!!.toInt()
                talkgroups = talkgroups + TalkgroupContact(channel.txTalkgroupId!!, added.fields["talkgroupName"] ?: "TG $number", number)
            }
            var zones = result.zones
            // With a zone layout the layout places it; the editor puts it there when adding it.
            val zoneId = added.zoneId?.takeIf { edits.zones == null }?.let { id ->
                if (zones.any { it.id == id }) return@let id
                report += ReportEntry(Severity.WARN, stage, "EDIT_NEW_CHANNEL", channel.name, "added to a zone that is gone; put in zone \"$NEW_ZONE_NAME\"")
                if (zones.none { it.id == NEW_ZONE }) zones = zones + Zone(NEW_ZONE, NEW_ZONE_NAME, emptyList())
                NEW_ZONE
            }
            zones = zones.map { if (it.id == zoneId) it.copy(channelIds = it.channelIds + channel.id) else it }
            result = result.copy(channels = result.channels + channel, zones = zones, talkgroups = talkgroups)
            added.fields["scanList"]?.let { result = inScanList(result, channel.id, it) }
            report += ReportEntry(Severity.INFO, stage, "EDIT_ADDED", channel.name, "added by hand; it is in no pool")
        }
        return result
    }

    /** The IR channel of an added one, from its checked, stored values. */
    private fun channel(added: AddedChannel): Channel {
        val f = added.fields
        val rx = hz(f.getValue("rxMhz")!!)
        val tx = f["txMhz"]?.let(::hz) ?: rx
        val power = Power.valueOf(f.getValue("power")!!.uppercase())
        return if (added.kind() == AddedChannel.DMR) {
            DigitalChannel(
                id = added.id,
                name = f.getValue("name")!!,
                rxHz = rx,
                txHz = tx,
                power = power,
                colorCode = f.getValue("colorCode")!!.toInt(),
                timeslot = if (f["timeslot"] == "2") Timeslot.TS2 else Timeslot.TS1,
                txTalkgroupId = StableIds.talkgroup(f.getValue("network")!!, f.getValue("talkgroup")!!.toInt()),
            )
        } else {
            AnalogChannel(
                id = added.id,
                name = f.getValue("name")!!,
                rxHz = rx,
                txHz = tx,
                power = power,
                bandwidth = Bandwidth.valueOf((f["bandwidth"] ?: "wide").uppercase()),
                rxTone = f["rxTone"]?.let(Tone::parse),
                txTone = f["txTone"]?.let(Tone::parse),
            )
        }
    }

    private fun hz(mhz: String): Long = BigDecimal(mhz).movePointRight(6).longValueExact()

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

    /** [edited] laid out by [layout] (from [CodeplugEditor.layout]), reporting the channels it placed. */
    private fun withLayout(original: CodeplugIR, edited: CodeplugIR, layout: ZoneLayout, report: MutableList<ReportEntry>): CodeplugIR {
        val present = edited.channels.map { it.id }.toSet()
        val names = original.channels.associate { it.id to it.name }
        layout.added.filterKeys { it in present }.forEach { (id, zone) ->
            report += ReportEntry(Severity.WARN, stage, "EDIT_NEW_CHANNEL", names[id] ?: id, "not in the edited zones; put in zone \"$zone\"")
        }
        report += ReportEntry(Severity.INFO, stage, "EDIT_ZONES", "${layout.zones.size} zones", "zones and their channels laid out by hand")
        val zones = layout.zones.map { Zone(it.id, it.name, it.channelIds.filter { id -> id in present }) }
        val order = layout.order().withIndex().associate { (i, id) -> id to i }
        return edited.copy(zones = zones, channels = edited.channels.sortedBy { order[it.id] ?: Int.MAX_VALUE })
    }

    /**
     * [edited] without the zones (with [zones]) and scan lists (with [lists]) the edits emptied, and no channel pointing
     * at such a list.
     */
    private fun withoutEmptied(original: CodeplugIR, edited: CodeplugIR, report: MutableList<ReportEntry>, zones: Boolean, lists: Boolean): CodeplugIR {
        val hadChannels = (original.zones.filter { it.channelIds.isNotEmpty() }.map { it.id } +
            original.scanLists.filter { it.channelIds.isNotEmpty() }.map { it.id }).toSet()
        val emptied = if (zones) edited.zones.filter { it.channelIds.isEmpty() && it.id in hadChannels } else emptyList()
        val emptiedLists = if (!lists) emptyList() else
            edited.scanLists.filter { it.channelIds.isEmpty() && (it.id in hadChannels || original.scanLists.none { o -> o.id == it.id }) }
        if (emptied.isEmpty() && emptiedLists.isEmpty()) return edited
        (emptied.map { "zone" to it.name } + emptiedLists.map { "scan list" to it.name }).forEach { (kind, name) ->
            report += ReportEntry(Severity.INFO, stage, "EDIT_EMPTIED", name, "$kind left out, as the edits took all its channels")
        }
        val zoneIds = emptied.map { it.id }.toSet()
        val listIds = emptiedLists.map { it.id }.toSet()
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
        /** The zone channels new to the pool go to when their transformed zone is not laid out. */
        const val NEW_ZONE = "zone-new"
        const val NEW_ZONE_NAME = "New"

        /**
         * The zones [edits] give [transformed] (the codeplug the edits apply to), every channel of it
         * counted, hidden ones too: the edited layout without the channels it no longer has, and with
         * those it does not place (new to the pool) added to the laid-out zone with their transformed
         * zone's id, or else to `New`; without an edited layout, the transforms' zones.
         */
        fun layout(transformed: CodeplugIR, edits: CodeplugEdits): ZoneLayout {
            val all = transformed.channels.map { it.id }
            val layout = edits.zones
            if (layout == null) {
                val zones = transformed.zones.map { LayoutZone(it.id, it.name, it.channelIds) }
                val zoned = zones.flatMap { it.channelIds }.toSet()
                return ZoneLayout(zones, all.filterNot { it in zoned })
            }
            val present = all.toSet()
            val zones = layout.map { it.copy(channelIds = it.channelIds.filter { id -> id in present }.distinct()) }.toMutableList()
            val placed = zones.flatMap { it.channelIds }.toSet() + edits.unzoned
            val home = mutableMapOf<String, String>()
            transformed.zones.forEach { zone -> zone.channelIds.forEach { home.putIfAbsent(it, zone.id) } }
            val added = linkedMapOf<String, String>()
            all.filterNot { it in placed }.forEach { id ->
                val index = zones.indexOfFirst { it.id == home[id] }.takeIf { it >= 0 }
                    ?: zones.indexOfFirst { it.id == NEW_ZONE }.takeIf { it >= 0 }
                    ?: zones.size.also { zones += LayoutZone(NEW_ZONE, NEW_ZONE_NAME, emptyList()) }
                zones[index] = zones[index].copy(channelIds = zones[index].channelIds + id)
                added[id] = zones[index].name
            }
            return ZoneLayout(zones, edits.unzoned.filter { it in present }.distinct(), added)
        }

        /**
         * The scan lists [edits] give [fielded] (the codeplug the edits apply to, with the channels' field edits),
         * every channel of it counted, hidden ones too: the edited layout without the channels it no longer has, and
         * with those it does not place (new to the pool) added to the laid-out list with their own list's id, or to
         * none; without an edited layout, [fielded]'s lists (ADR-0050, decision 9).
         */
        private fun laidOutScanLists(fielded: CodeplugIR, edits: CodeplugEdits): ScanListLayout {
            val all = fielded.channels.map { it.id }
            val layout = edits.scanLists
            if (layout == null) {
                val lists = fielded.scanLists.map { LayoutScanList(it.id, it.name, it.channelIds) }
                val scanned = lists.flatMap { it.channelIds }.toSet()
                return ScanListLayout(lists, all.filterNot { it in scanned })
            }
            val present = all.toSet()
            val lists = layout.map { it.copy(channelIds = it.channelIds.filter { id -> id in present }.distinct()) }.toMutableList()
            val placed = lists.flatMap { it.channelIds }.toSet() + edits.unscanned
            val home = HashMap<String, String>()
            fielded.scanLists.forEach { list -> list.channelIds.forEach { home.putIfAbsent(it, list.id) } }
            val added = linkedMapOf<String, String?>()
            val unscanned = edits.unscanned.filter { it in present }.distinct().toMutableList()
            all.filterNot { it in placed }.forEach { id ->
                val index = lists.indexOfFirst { it.id == home[id] }
                if (index < 0) {
                    unscanned += id
                    added[id] = null
                } else {
                    lists[index] = lists[index].copy(channelIds = lists[index].channelIds + id)
                    added[id] = lists[index].name
                }
            }
            return ScanListLayout(lists, unscanned, added)
        }

        /** The report stage of [layer]'s edits: `edit:common`, or `edit:<plugin>/<profile>`. */
        fun stage(layer: String): String = "edit:$layer"
    }
}
