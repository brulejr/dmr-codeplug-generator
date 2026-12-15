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

import io.brulejr.pluginapi.ir.RxGroupList
import io.brulejr.pluginapi.ir.ScanList
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.report.ReportEntry

/**
 * A recipe's codeplug in one of its views, built from the pool as it is now (ADR-0032, ADR-0044):
 * raw, common (before the fit to a device), or fitted and prepared for one of its radios. It holds
 * no radio settings: the preview builds with placeholders.
 *
 * @property view the [PreviewView] value it was built for
 * @property counts the selection and the codeplug, by kind, with the report's warnings and errors
 * @property entries the report entries of selection, expansion and, as the view goes on, the transforms, the fit
 *   and the target's preparing
 * @property contacts the recipe's DMR contacts; null when its contacts section is off
 */
data class CodeplugPreview(
    val view: String,
    val counts: Map<String, Int>,
    val channels: List<PreviewChannel>,
    val zones: List<Zone>,
    val scanLists: List<ScanList>,
    val rxGroupLists: List<RxGroupList>,
    val talkgroups: List<TalkgroupContact>,
    val entries: List<ReportEntry>,
    val contacts: PreviewContacts? = null,
) {
    /** The ids of the channels in no zone. */
    fun unzoned(): List<String> {
        val zoned = zones.flatMap { it.channelIds }.toSet()
        return channels.map { it.id }.filterNot { it in zoned }
    }

    /**
     * The zones in order, then the channels in no zone, each with its channels until [budget]
     * channel rows have been listed; the zones after that have only their counts.
     */
    fun zonesWithin(budget: Int): List<PreviewZone> {
        val byId = channels.associateBy { it.id }
        var left = budget
        fun zone(name: String?, ids: List<String>): PreviewZone {
            val members = ids.mapNotNull(byId::get)
            val listed = members.takeIf { it.size <= left }
            if (listed != null) left -= listed.size else left = 0
            return PreviewZone(name, members.size, listed)
        }
        val unzoned = unzoned()
        return zones.map { zone(it.name, it.channelIds) } + (if (unzoned.isEmpty()) emptyList() else listOf(zone(null, unzoned)))
    }

    /** The talkgroups of [list], by name. */
    fun talkgroupNames(list: RxGroupList): List<String> {
        val names = talkgroups.associate { it.id to it.name }
        return list.talkgroupIds.mapNotNull(names::get)
    }

    /** The entries to list: the first [SHOWN_PER_CODE] of each code, in order. */
    fun shownEntries(): List<ReportEntry> = shownEntries(entries)

    /** How many entries of each code [shownEntries] leaves out; only codes with some left out. */
    fun hiddenCounts(): Map<String, Int> = hiddenCounts(entries)
}
