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

package io.brulejr.plugins.transform.core

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.candidate.CandidateSimplex
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.transform.TransformContext
import io.brulejr.pluginapi.transform.TransformPlugin

/**
 * Sorts the codeplug (ADR-0029): channels inside each zone and scan list by [CHANNELS], zones and scan lists by
 * [ZONES], with simplex-only zones last unless [SIMPLEX_LAST] is off, and RX group lists by name. The codeplug's own channel list follows
 * the zones, so the fit cuts from the last zone. Every sort ends on stable ids, so the same data always gives
 * the same codeplug and a change to one repeater changes only its zone.
 */
class OrderTransformPlugin : TransformPlugin {
    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.TRANSFORM,
        name = "Order",
        description = "Sorts channels inside each zone, and the zones, so small data changes give small codeplug changes.",
        parameters = listOf(
            ParameterSpec(
                key = CHANNELS,
                label = "Channels by",
                type = ParameterType.Choice(
                    listOf(
                        ParameterOption(BY_TALKGROUP, "Talkgroup number, then timeslot"),
                        ParameterOption(BY_TIMESLOT, "Timeslot, then talkgroup number"),
                        ParameterOption(BY_NAME, "Name"),
                        ParameterOption(BY_FREQUENCY, "Frequency"),
                    ),
                ),
                default = BY_TALKGROUP,
            ),
            ParameterSpec(
                key = ZONES,
                label = "Zones by",
                type = ParameterType.Choice(listOf(ParameterOption(BY_NAME, "Name"), ParameterOption(KEEP, "As the Zones step made them"))),
                default = BY_NAME,
            ),
            ParameterSpec(key = SIMPLEX_LAST, label = "Simplex zones last", type = ParameterType.Bool, default = "true"),
        ),
    )

    override fun apply(input: CodeplugIR, params: ParameterValues, ctx: TransformContext): CodeplugIR {
        val numbers = input.talkgroups.associate { it.id to it.number }
        val byId = input.channels.associateBy { it.id }
        val channelOrder = channelComparator(params.choice(CHANNELS) ?: BY_TALKGROUP, numbers)
        val simplexLast = if (params.has(SIMPLEX_LAST)) params.bool(SIMPLEX_LAST) else true
        val byName = (params.choice(ZONES) ?: BY_NAME) == BY_NAME

        fun simplexOnly(ids: List<String>) = ids.isNotEmpty() &&
            ids.all { id -> byId[id]?.provenance?.candidateId?.let(ctx::candidate) is CandidateSimplex }
        fun sortIds(ids: List<String>) = ids.mapNotNull(byId::get).sortedWith(channelOrder).map { it.id }
        fun <T> sortGroups(groups: List<T>, name: (T) -> String, ids: (T) -> List<String>): List<T> {
            // Worked out once per group, not at each comparison.
            val simplex = groups.map { simplexLast && simplexOnly(ids(it)) }
            val keyed = groups.withIndex().sortedWith(
                compareBy<IndexedValue<T>>({ simplex[it.index] })
                    .thenBy { if (byName) name(it.value).lowercase() else "" }
                    .thenBy { if (byName) name(it.value) else "" }
                    .thenBy { it.index },
            )
            return keyed.map { it.value }
        }

        val zones = sortGroups(input.zones.map { it.copy(channelIds = sortIds(it.channelIds)) }, { it.name }, { it.channelIds })
        val scanLists = sortGroups(input.scanLists.map { it.copy(channelIds = sortIds(it.channelIds)) }, { it.name }, { it.channelIds })
        val zoned = zones.flatMap { it.channelIds }.distinct()
        val zonedIds = zoned.toSet()
        val rest = input.channels.filter { it.id !in zonedIds }.sortedWith(channelOrder)
        // RX group lists keep no order of their own, so they go by name and stable id.
        val rxGroupLists = input.rxGroupLists.sortedWith(compareBy({ it.name.lowercase() }, { it.name }, { it.id }))
        return input.copy(channels = zoned.mapNotNull(byId::get) + rest, zones = zones, scanLists = scanLists, rxGroupLists = rxGroupLists)
    }

    private fun channelComparator(by: String, numbers: Map<String, Int>): Comparator<Channel> {
        // FM channels have no talkgroup; they sort after DMR ones in the talkgroup and timeslot orders.
        val number = { c: Channel -> (c as? DigitalChannel)?.txTalkgroupId?.let(numbers::get) ?: Int.MAX_VALUE }
        val slot = { c: Channel -> (c as? DigitalChannel)?.timeslot?.ordinal ?: Int.MAX_VALUE }
        val primary: Comparator<Channel> = when (by) {
            BY_TIMESLOT -> compareBy(slot, number)
            BY_NAME -> compareBy<Channel> { it.name.lowercase() }.thenBy { it.name }
            BY_FREQUENCY -> compareBy({ it.rxHz }, number, slot)
            else -> compareBy(number, slot)
        }
        return primary.thenBy { it.rxHz }.thenBy { it.name }.thenBy { it.id }
    }

    companion object {
        const val ID = "transform-order"
        const val CHANNELS = "channels"
        const val ZONES = "zones"
        const val SIMPLEX_LAST = "simplexLast"
        const val BY_TALKGROUP = "talkgroup"
        const val BY_TIMESLOT = "timeslot"
        const val BY_NAME = "name"
        const val BY_FREQUENCY = "frequency"
        const val KEEP = "keep"
    }
}
