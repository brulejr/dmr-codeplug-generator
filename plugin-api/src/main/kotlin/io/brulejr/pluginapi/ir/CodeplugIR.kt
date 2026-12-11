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

package io.brulejr.pluginapi.ir

/**
 * One generated codeplug, vendor-neutral, built per generation and never stored
 * (PLAN.md §5.5). Elements refer to each other by id. Construction checks that ids are
 * unique within each kind and that every reference points at an element that exists, so a
 * faulty transform fails where it went wrong rather than in a radio's CPS (ADR-0018).
 */
data class CodeplugIR(
    val settings: RadioSettings,
    val channels: List<Channel> = emptyList(),
    val zones: List<Zone> = emptyList(),
    val scanLists: List<ScanList> = emptyList(),
    val rxGroupLists: List<RxGroupList> = emptyList(),
    val talkgroups: List<TalkgroupContact> = emptyList(),
) {
    init {
        val problems = buildList {
            duplicates("channel", channels.map { it.id })?.let(::add)
            duplicates("zone", zones.map { it.id })?.let(::add)
            duplicates("scan list", scanLists.map { it.id })?.let(::add)
            duplicates("RX group list", rxGroupLists.map { it.id })?.let(::add)
            duplicates("talkgroup", talkgroups.map { it.id })?.let(::add)

            val channelIds = channels.map { it.id }.toSet()
            val scanListIds = scanLists.map { it.id }.toSet()
            val groupListIds = rxGroupLists.map { it.id }.toSet()
            val talkgroupIds = talkgroups.map { it.id }.toSet()
            zones.forEach { zone -> missing("zone '${zone.id}'", "channels", zone.channelIds, channelIds)?.let(::add) }
            scanLists.forEach { list -> missing("scan list '${list.id}'", "channels", list.channelIds, channelIds)?.let(::add) }
            rxGroupLists.forEach { list -> missing("RX group list '${list.id}'", "talkgroups", list.talkgroupIds, talkgroupIds)?.let(::add) }
            channels.forEach { channel ->
                missing("channel '${channel.id}'", "scan list", listOfNotNull(channel.scanListId), scanListIds)?.let(::add)
                if (channel is DigitalChannel) {
                    missing("channel '${channel.id}'", "talkgroup", listOfNotNull(channel.txTalkgroupId), talkgroupIds)?.let(::add)
                    missing("channel '${channel.id}'", "RX group list", listOfNotNull(channel.rxGroupListId), groupListIds)?.let(::add)
                }
            }
        }
        require(problems.isEmpty()) { "inconsistent codeplug: ${problems.joinToString("; ")}" }
    }

    private companion object {
        fun duplicates(kind: String, ids: List<String>): String? =
            ids.groupBy { it }.filterValues { it.size > 1 }.keys.takeIf { it.isNotEmpty() }?.let { "duplicate $kind ids $it" }

        fun missing(owner: String, kind: String, refs: List<String>, known: Set<String>): String? =
            refs.filterNot { it in known }.takeIf { it.isNotEmpty() }?.let { "$owner refers to unknown $kind $it" }
    }
}
