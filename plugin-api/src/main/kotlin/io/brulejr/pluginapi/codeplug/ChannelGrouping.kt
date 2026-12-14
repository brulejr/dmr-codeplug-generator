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

package io.brulejr.pluginapi.codeplug

import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceRepeater
import io.brulejr.pluginapi.source.SourceSimplex
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment

/**
 * Turns a codeplug's channels into the pool's records (ADR-0021), for every codeplug import
 * (ADR-0041). A codeplug has one channel per
 * talkgroup, so channels on the same frequency pair are one repeater, and its digital channels'
 * contacts and timeslots are the repeater's talkgroup plan. Zones that name different places
 * (`NH Campton`, `MA Chelmsford`) hold different repeaters even on the same pair; channels in
 * zones without a place (`Testing`) join the pair's repeater. Channels whose transmit and
 * receive frequencies are equal are simplex channels.
 *
 * @param network the network the codeplug's talkgroups belong to
 * @param skipZones zones whose channels are left out (case ignored), such as a test zone
 */
class ChannelGrouping(private val network: String, skipZones: Collection<String>) {

    private val skip = skipZones.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    fun group(all: List<CodeplugChannel>, warn: (String, Int?) -> Unit): SourceBatch {
        val skipped = all.filter { it.zone.lowercase() in skip }
        if (skipped.isNotEmpty()) {
            warn("left out ${skipped.size} channels in zones ${skipped.map { it.zone }.distinct().joinToString(", ")}", null)
        }
        val channels = all - skipped.toSet()
        require(channels.isNotEmpty()) { "the file has no channels to import" }

        val talkgroups = linkedMapOf<Int, SourceTalkgroup>()
        val assignments = mutableListOf<SourceTalkgroupAssignment>()
        val repeaters = channels.filter { it.rxHz != it.txHz }.groupBy { it.rxHz to it.txHz }.flatMap { (pair, onPair) ->
            byPlace(onPair).map { (place, group) ->
                val repeater = repeater(pair.first, pair.second, place, group, warn)
                plan(repeater.nativeKey, group, talkgroups, warn).forEach { assignments += it }
                repeater
            }
        }
        val simplex = channels.filter { it.rxHz == it.txHz }.groupBy { it.rxHz to it.digital }.map { (_, group) -> simplex(group, warn) }
        val privateCalls = channels.count { it.digital && it.contactNumber != null && !it.contactIsGroup }
        if (privateCalls > 0) warn("$privateCalls channels call a private contact rather than a talkgroup; they add nothing to a talkgroup plan", null)
        return SourceBatch(repeaters, simplex, talkgroups.values.toList(), assignments)
    }

    /**
     * The repeaters on one frequency pair, by the place their zones name. A channel in a zone
     * without a place goes to the repeater with its color code, or else to the first one.
     */
    private fun byPlace(onPair: List<CodeplugChannel>): List<Pair<ZonePlace?, List<CodeplugChannel>>> {
        val placed = onPair.filter { ZonePlace.of(it.zone) != null }.groupBy { ZonePlace.of(it.zone) }
        if (placed.isEmpty()) return listOf(null to onPair)
        val groups = placed.mapValues { it.value.toMutableList() }
        for (channel in onPair.filter { ZonePlace.of(it.zone) == null }) {
            val sameCode = groups.entries.filter { (_, g) -> channel.colorCode != null && g.any { it.colorCode == channel.colorCode } }
            (sameCode.singleOrNull() ?: groups.entries.first()).value += channel
        }
        return groups.map { it.key to it.value.sortedBy { c -> onPair.indexOf(c) } }
    }

    private fun repeater(rxHz: Long, txHz: Long, place: ZonePlace?, group: List<CodeplugChannel>, warn: (String, Int?) -> Unit): SourceRepeater {
        val digital = group.filter { it.digital }
        val analog = group.filterNot { it.digital }
        val mode = when {
            digital.isNotEmpty() && analog.isNotEmpty() -> RepeaterMode.MIXED
            digital.isNotEmpty() -> RepeaterMode.DMR
            else -> RepeaterMode.FM
        }
        val label = "${mhz(rxHz)} MHz" + (place?.let { " in ${it.city}, ${it.region}" } ?: "")
        val colorCode = agreed(label, "color code", digital, { it.colorCode }, warn)
        val tones = agreed(label, "tones", analog, { Tones(it.txTone, it.rxTone) }, warn)
        return SourceRepeater(
            // The place is part of the key: one frequency pair can be two repeaters in two places.
            nativeKey = "$rxHz-$txHz" + (place?.let { "@${it.region}/${it.city}" } ?: ""),
            callsign = group.firstNotNullOfOrNull { callsignIn(it.name) },
            name = name(mode, rxHz, place, group),
            rxHz = rxHz,
            txHz = txHz,
            mode = mode,
            colorCode = colorCode ?: if (mode == RepeaterMode.FM) null else 1.also {
                warn("$label: no channel gives a color code; using 1", null)
            },
            txTone = tones?.tx,
            rxTone = tones?.rx,
            city = place?.city,
            region = place?.region,
            country = place?.country,
            network = if (mode == RepeaterMode.FM) null else network,
        )
    }

    private fun plan(
        repeaterKey: String,
        group: List<CodeplugChannel>,
        talkgroups: MutableMap<Int, SourceTalkgroup>,
        warn: (String, Int?) -> Unit,
    ): List<SourceTalkgroupAssignment> {
        val entries = linkedSetOf<SourceTalkgroupAssignment>()
        for (channel in group.filter { it.digital && it.contactIsGroup }) {
            val number = channel.contactNumber ?: continue
            val timeslot = channel.timeslot
            if (timeslot == null) {
                warn("${channel.where}: no timeslot; talkgroup $number left out of the plan", channel.line)
                continue
            }
            if (number !in 1..16_777_215) {
                warn("${channel.where}: talkgroup $number is not a valid number", channel.line)
                continue
            }
            talkgroups.getOrPut(number) { SourceTalkgroup(network, number, talkgroupName(channel.contactName, number)) }
            entries += SourceTalkgroupAssignment(repeaterKey, network, number, timeslot)
        }
        return entries.toList()
    }

    private fun simplex(group: List<CodeplugChannel>, warn: (String, Int?) -> Unit): SourceSimplex {
        val first = group.first()
        val label = "${mhz(first.rxHz)} MHz simplex"
        val tones = if (first.digital) null else agreed(label, "tones", group, { Tones(it.txTone, it.rxTone) }, warn)
        return SourceSimplex(
            nativeKey = "simplex-${first.rxHz}-${if (first.digital) "DMR" else "FM"}",
            name = first.name,
            freqHz = first.rxHz,
            mode = if (first.digital) SimplexMode.DMR else SimplexMode.FM,
            colorCode = if (first.digital) agreed(label, "color code", group, { it.colorCode }, warn) ?: 1 else null,
            txTone = tones?.tx,
            rxTone = tones?.rx,
        )
    }

    /** The value most channels give, the first one on a tie; a warning when they disagree. */
    private fun <T> agreed(label: String, what: String, channels: List<CodeplugChannel>, of: (CodeplugChannel) -> T?, warn: (String, Int?) -> Unit): T? {
        val values = channels.mapNotNull { c -> of(c)?.let { c to it } }
        if (values.isEmpty()) return null
        val counts = values.groupingBy { it.second }.eachCount()
        val chosen = counts.entries.maxBy { it.value }.key.let { best ->
            values.first { counts[it.second] == counts[best] }.second
        }
        if (counts.size > 1) {
            val detail = values.groupBy({ it.second }, { it.first.zone }).entries
                .joinToString("; ") { (value, zones) -> "${show(value)} in ${zones.distinct().joinToString(", ")}" }
            warn("$label: channels disagree on the $what ($detail); using ${show(chosen)}", null)
        }
        return chosen
    }

    private fun show(value: Any?): String = when (value) {
        is Tones -> "TX ${value.tx?.text ?: "none"} / RX ${value.rx?.text ?: "none"}"
        else -> value.toString()
    }

    private data class Tones(val tx: Tone?, val rx: Tone?)

    companion object {
        private val CALLSIGN = Regex("\\b([A-Z]{1,2}[0-9][A-Z]{1,4})\\b")
        private val LEADING_NUMBER = Regex("^(\\d+)\\s+(.+)$")

        /** A callsign written in a channel name, such as `K1ABC Hill`. */
        fun callsignIn(name: String): String? = CALLSIGN.find(name)?.groupValues?.get(1)

        /** `Burke UHF DMR`; an FM repeater, or one without a place, keeps its first channel's name. */
        fun name(mode: RepeaterMode, rxHz: Long, place: ZonePlace?, group: List<CodeplugChannel>): String = when {
            mode == RepeaterMode.FM -> group.first().name
            place == null -> group.first { it.digital }.name
            mode == RepeaterMode.MIXED -> "${place.city} ${band(rxHz)} DMR/FM"
            else -> "${place.city} ${band(rxHz)} DMR"
        }

        /** The amateur band a frequency is in, by its usual name. */
        fun band(hz: Long): String = when (hz) {
            in 50_000_000L..54_000_000L -> "6m"
            in 144_000_000L..148_000_000L -> "VHF"
            in 222_000_000L..225_000_000L -> "220"
            in 420_000_000L..450_000_000L -> "UHF"
            in 902_000_000L..928_000_000L -> "900"
            else -> "${mhz(hz)} MHz"
        }

        /** A contact's name as a talkgroup's: `9 Local` is `Local` when 9 is its number. */
        fun talkgroupName(contactName: String?, number: Int): String? {
            val name = contactName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val match = LEADING_NUMBER.matchEntire(name)
            return if (match != null && match.groupValues[1].toIntOrNull() == number) match.groupValues[2] else name
        }

        private fun mhz(hz: Long): String = "%.4f".format(java.util.Locale.ROOT, hz / 1_000_000.0).trimEnd('0').let { if (it.endsWith('.')) it + "0" else it }
    }
}
