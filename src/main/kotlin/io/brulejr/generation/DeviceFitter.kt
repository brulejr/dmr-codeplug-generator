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

import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.RxGroupList
import io.brulejr.pluginapi.ir.ScanList
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.naming.NameFit
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.DeviceFeature
import io.brulejr.pluginapi.target.DeviceProfile

/**
 * Fits a codeplug to a device profile (ADR-0029): changes only what the profile forces, in a
 * fixed order (features, channels, talkgroups, RX group lists, zones, scan lists, names),
 * and reports every change at stage `fit`. Shaping the codeplug is the transforms' work.
 */
class DeviceFitter(private val profile: DeviceProfile) {

    private val limits = profile.limits
    private val report = mutableListOf<ReportEntry>()

    fun fit(input: CodeplugIR): FitResult {
        report.clear()
        var channels = features(input.channels)
        channels = channelCount(channels)
        val talkgroupFit = talkgroups(input.talkgroups, channels)
        channels = talkgroupFit.second
        val talkgroups = talkgroupFit.first
        val groupListFit = rxGroupLists(input.rxGroupLists, talkgroups.map { it.id }.toSet(), channels)
        channels = groupListFit.second
        val zones = zones(input.zones, channels.map { it.id }.toSet())
        val scanListFit = scanLists(input.scanLists, channels)
        channels = scanListFit.second
        val ir = names(input.copy(channels = channels, talkgroups = talkgroups, rxGroupLists = groupListFit.first, zones = zones, scanLists = scanListFit.first))
        return FitResult(ir, report.toList())
    }

    private fun features(channels: List<Channel>): List<Channel> = channels.filter { channel ->
        when {
            channel is AnalogChannel && DeviceFeature.ANALOG !in profile.features ->
                drop("FIT_MODE", channel.name, "${profile.name} has no analog (FM) channels")
            channel is DigitalChannel && DeviceFeature.DMR !in profile.features ->
                drop("FIT_MODE", channel.name, "${profile.name} has no DMR channels")
            channel is DigitalChannel && channel.timeslot == Timeslot.TS2 && DeviceFeature.DUAL_TIMESLOT !in profile.features ->
                drop("FIT_TIMESLOT", channel.name, "${profile.name} has timeslot 1 only")
            else -> true
        }
    }

    private fun channelCount(channels: List<Channel>): List<Channel> {
        val max = limits.maxChannels ?: return channels
        channels.drop(max).forEach { drop("FIT_CHANNELS", it.name, "${profile.name} holds ${count(max)} channels; this one is past them") }
        return channels.take(max)
    }

    /** Keeps the talkgroups most channels use, ties in IR order; drops channels whose talkgroup goes. */
    private fun talkgroups(talkgroups: List<TalkgroupContact>, channels: List<Channel>): Pair<List<TalkgroupContact>, List<Channel>> {
        val max = limits.maxTalkgroups
        if (max == null || talkgroups.size <= max) return talkgroups to channels
        val uses = channels.filterIsInstance<DigitalChannel>().groupingBy { it.txTalkgroupId }.eachCount()
        val kept = talkgroups.withIndex()
            .sortedWith(compareByDescending<IndexedValue<TalkgroupContact>> { uses[it.value.id] ?: 0 }.thenBy { it.index })
            .take(max).map { it.value.id }.toSet()
        talkgroups.filterNot { it.id in kept }.forEach { drop("FIT_TALKGROUPS", it.name, "${profile.name} holds ${count(max)} talkgroups; it is one of the least used") }
        val keptChannels = channels.filter { channel ->
            val tg = (channel as? DigitalChannel)?.txTalkgroupId
            if (tg == null || tg in kept) true else drop("FIT_TALKGROUPS", channel.name, "its talkgroup did not fit in ${profile.name}")
        }
        return talkgroups.filter { it.id in kept } to keptChannels
    }

    private fun rxGroupLists(lists: List<RxGroupList>, talkgroups: Set<String>, channels: List<Channel>): Pair<List<RxGroupList>, List<Channel>> {
        val perList = limits.maxTalkgroupsPerRxGroupList
        var fitted = lists.mapNotNull { list ->
            val members = list.talkgroupIds.filter { it in talkgroups }
            if (members.isEmpty()) {
                drop("FIT_RX_GROUP_LISTS", list.name, "none of its talkgroups fit in ${profile.name}")
                return@mapNotNull null
            }
            if (perList != null && members.size > perList) {
                change("FIT_RX_GROUP_LIST", list.name, "kept the first $perList of ${members.size} talkgroups, as ${profile.name} holds")
                list.copy(talkgroupIds = members.take(perList))
            } else {
                list.copy(talkgroupIds = members)
            }
        }
        limits.maxRxGroupLists?.let { max ->
            fitted.drop(max).forEach { drop("FIT_RX_GROUP_LISTS", it.name, "${profile.name} holds ${count(max)} RX group lists; its channels keep none") }
            fitted = fitted.take(max)
        }
        val kept = fitted.map { it.id }.toSet()
        return fitted to channels.map { channel ->
            if (channel is DigitalChannel && channel.rxGroupListId != null && channel.rxGroupListId !in kept) channel.copy(rxGroupListId = null) else channel
        }
    }

    private fun zones(zones: List<Zone>, channels: Set<String>): List<Zone> {
        val perZone = limits.maxChannelsPerZone
        var fitted = zones.flatMap { zone ->
            val members = zone.channelIds.filter { it in channels }
            when {
                members.isEmpty() -> {
                    drop("FIT_ZONES", zone.name, "none of its channels fit in ${profile.name}")
                    emptyList()
                }
                perZone != null && members.size > perZone -> {
                    val parts = members.chunked(perZone)
                    change("FIT_ZONE_SPLIT", zone.name, "${members.size} channels in ${parts.size} zones of at most $perZone, as ${profile.name} holds")
                    parts.mapIndexed { i, part -> Zone("${zone.id}-${i + 1}", partName(zone.name, i + 1, limits.zoneNameLength), part) }
                }
                else -> listOf(zone.copy(channelIds = members))
            }
        }
        limits.maxZones?.let { max ->
            fitted.drop(max).forEach { drop("FIT_ZONES", it.name, "${profile.name} holds ${count(max)} zones; its channels stay outside any zone") }
            fitted = fitted.take(max)
        }
        return fitted
    }

    private fun scanLists(lists: List<ScanList>, channels: List<Channel>): Pair<List<ScanList>, List<Channel>> {
        val present = channels.map { it.id }.toSet()
        val perList = limits.maxChannelsPerScanList
        // Each original list's parts, in order; a list that is not split is its own only part.
        val parts = linkedMapOf<String, List<ScanList>>()
        lists.forEach { list ->
            val members = list.channelIds.filter { it in present }
            parts[list.id] = if (perList != null && members.size > perList) {
                val chunks = members.chunked(perList)
                change("FIT_SCAN_LIST_SPLIT", list.name, "${members.size} channels in ${chunks.size} scan lists of at most $perList, as ${profile.name} holds")
                chunks.mapIndexed { i, chunk -> ScanList("${list.id}-${i + 1}", partName(list.name, i + 1, limits.scanListNameLength), chunk) }
            } else {
                listOf(list.copy(channelIds = members))
            }
        }
        var fitted = parts.values.flatten()
        limits.maxScanLists?.let { max ->
            fitted.drop(max).forEach { drop("FIT_SCAN_LISTS", it.name, "${profile.name} holds ${count(max)} scan lists; its channels keep none") }
            fitted = fitted.take(max)
        }
        val kept = fitted.map { it.id }.toSet()
        return fitted to channels.map { channel ->
            val listId = channel.scanListId ?: return@map channel
            val listParts = parts[listId].orEmpty()
            // A channel follows its list into the part holding it, or else the first part.
            val target = (listParts.firstOrNull { channel.id in it.channelIds } ?: listParts.firstOrNull())?.id?.takeIf { it in kept }
            if (target == listId) channel else withScanList(channel, target)
        }
    }

    private fun names(ir: CodeplugIR): CodeplugIR {
        val channels = ir.channels.map { channel ->
            val name = NameFit.shorten(channel.name, limits.channelNameLength)
            if (name == channel.name) {
                channel
            } else {
                renamed("channel", channel.name, name, limits.channelNameLength)
                withName(channel, name)
            }
        }
        val zones = uniqueNames("zone", ir.zones.map { it.name }, limits.zoneNameLength).let { names -> ir.zones.mapIndexed { i, z -> z.copy(name = names[i]) } }
        val scanLists = uniqueNames("scan list", ir.scanLists.map { it.name }, limits.scanListNameLength).let { names -> ir.scanLists.mapIndexed { i, l -> l.copy(name = names[i]) } }
        val groupLists = uniqueNames("RX group list", ir.rxGroupLists.map { it.name }, limits.rxGroupListNameLength).let { names -> ir.rxGroupLists.mapIndexed { i, l -> l.copy(name = names[i]) } }
        val talkgroups = uniqueNames("talkgroup", ir.talkgroups.map { it.name }, limits.talkgroupNameLength).let { names -> ir.talkgroups.mapIndexed { i, t -> t.copy(name = names[i]) } }
        return ir.copy(channels = channels, zones = zones, scanLists = scanLists, rxGroupLists = groupLists, talkgroups = talkgroups)
    }

    private fun uniqueNames(kind: String, names: List<String>, max: Int?): List<String> {
        val fitted = NameFit.unique(names, max)
        names.zip(fitted).filter { (old, new) -> old != new }.forEach { (old, new) -> renamed(kind, old, new, max) }
        return fitted
    }

    private fun renamed(kind: String, old: String, new: String, max: Int?) =
        change("FIT_NAME", old, "$kind renamed to \"$new\"" + (max?.let { ", as ${profile.name} shows $it characters" } ?: ", to keep names unique"))

    /** A part's name, `Name 2`, with the base shortened so the number survives. */
    private fun partName(base: String, part: Int, max: Int?): String {
        val suffix = " $part"
        return NameFit.shorten(base, max?.let { it - suffix.length }) + suffix
    }

    private fun withName(channel: Channel, name: String): Channel = when (channel) {
        is AnalogChannel -> channel.copy(name = name)
        is DigitalChannel -> channel.copy(name = name)
    }

    private fun withScanList(channel: Channel, scanListId: String?): Channel = when (channel) {
        is AnalogChannel -> channel.copy(scanListId = scanListId)
        is DigitalChannel -> channel.copy(scanListId = scanListId)
    }

    /** Records a dropped item; returns false, so it can end a filter. */
    private fun drop(code: String, subject: String, detail: String): Boolean {
        report += ReportEntry(Severity.WARN, ReportStage.FIT, code, subject, detail)
        return false
    }

    private fun change(code: String, subject: String, detail: String) {
        report += ReportEntry(Severity.INFO, ReportStage.FIT, code, subject, detail)
    }

    private fun count(n: Int) = "%,d".format(n)
}
