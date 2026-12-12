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
import io.brulejr.pluginapi.candidate.CandidateRepeater
import io.brulejr.pluginapi.candidate.CandidateSet
import io.brulejr.pluginapi.candidate.CandidateSimplex
import io.brulejr.pluginapi.candidate.CandidateTalkgroup
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.Provenance
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.ir.RxGroupList
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity

/**
 * Turns candidates into the codeplug IR by the M1 rules of ADR-0013: a channel per talkgroup
 * and timeslot of a DMR repeater's plan, an FM channel per FM repeater, both for a mixed one,
 * a channel per simplex row; one RX group list per plan (equal lists merged); one zone named
 * after the recipe, channels ordered by name and then receive frequency. Power is high and FM
 * bandwidth wide until M4 makes them recipe options.
 */
class Expander(
    private val zoneName: String,
    private val settings: RadioSettings,
    private val power: Power = POWER,
    private val bandwidth: Bandwidth = BANDWIDTH,
) {

    fun expand(candidates: CandidateSet): ExpansionResult {
        val report = mutableListOf<ReportEntry>()
        val talkgroupsById = candidates.talkgroups.associateBy { it.id }
        val usedTalkgroups = linkedMapOf<String, TalkgroupContact>()
        val groupLists = linkedMapOf<String, RxGroupList>()
        val channels = mutableListOf<Channel>()

        fun contact(talkgroup: CandidateTalkgroup) = usedTalkgroups.getOrPut(talkgroup.id) {
            TalkgroupContact(talkgroup.id, talkgroup.name?.takeIf { it.isNotBlank() } ?: "TG ${talkgroup.number}", talkgroup.number)
        }

        candidates.repeaters.forEach { repeater ->
            val subject = listOfNotNull(repeater.name, repeater.callsign).joinToString(" ")
            if (repeater.mode != RepeaterMode.DMR) channels += analog(repeater)
            if (repeater.mode == RepeaterMode.FM) return@forEach
            if (repeater.talkgroupPlan.isEmpty()) {
                report += ReportEntry(Severity.WARN, ReportStage.EXPAND, "NO_TALKGROUP_PLAN", subject, "no talkgroups, so no DMR channels")
                return@forEach
            }
            val planTalkgroups = repeater.talkgroupPlan.map { it.talkgroupId }.distinct()
            val listId = StableIds.rxGroupList(planTalkgroups)
            groupLists.getOrPut(listId) { RxGroupList(listId, repeater.name, planTalkgroups) }
            repeater.talkgroupPlan.forEach { entry ->
                val talkgroup = contact(talkgroupsById.getValue(entry.talkgroupId))
                channels += DigitalChannel(
                    id = StableIds.digitalChannel(repeater.poolId, talkgroup.number, entry.timeslot),
                    name = "${repeater.name} ${talkgroup.name}",
                    rxHz = repeater.rxHz,
                    txHz = repeater.txHz,
                    power = power,
                    colorCode = repeater.colorCode!!,
                    timeslot = entry.timeslot,
                    txTalkgroupId = talkgroup.id,
                    rxGroupListId = listId,
                    provenance = Provenance(repeater.id, repeater.sourceIds),
                )
            }
        }

        candidates.simplex.forEach { simplex ->
            channels += when (simplex.mode) {
                SimplexMode.FM -> AnalogChannel(
                    id = StableIds.simplexChannel(simplex.poolId),
                    name = simplex.name,
                    rxHz = simplex.freqHz,
                    txHz = simplex.freqHz,
                    power = power,
                    bandwidth = bandwidth,
                    rxTone = simplex.rxTone,
                    txTone = simplex.txTone,
                    provenance = Provenance(simplex.id, simplex.sourceIds),
                )
                SimplexMode.DMR -> digitalSimplex(simplex, usedTalkgroups.getOrPut(SIMPLEX_TALKGROUP.id) { SIMPLEX_TALKGROUP })
            }
        }

        val ordered = channels.distinctBy { it.id }.sortedWith(compareBy<Channel>({ it.name.lowercase() }, { it.rxHz }, { it.id }))
        val zones = if (ordered.isEmpty()) {
            report += ReportEntry(Severity.WARN, ReportStage.EXPAND, "NO_CHANNELS", zoneName, "the selection gave no channels")
            emptyList()
        } else {
            listOf(Zone(StableIds.zone(zoneName), zoneName, ordered.map { it.id }))
        }
        val ir = CodeplugIR(
            settings = settings,
            channels = ordered,
            zones = zones,
            rxGroupLists = groupLists.values.toList(),
            talkgroups = usedTalkgroups.values.sortedWith(compareBy({ it.number }, { it.id })),
        )
        return ExpansionResult(ir, report)
    }

    private fun analog(repeater: CandidateRepeater) = AnalogChannel(
        id = StableIds.analogChannel(repeater.poolId),
        name = if (repeater.mode == RepeaterMode.MIXED) "${repeater.name} FM" else repeater.name,
        rxHz = repeater.rxHz,
        txHz = repeater.txHz,
        power = power,
        bandwidth = bandwidth,
        rxTone = repeater.rxTone,
        txTone = repeater.txTone,
        provenance = Provenance(repeater.id, repeater.sourceIds),
    )

    private fun digitalSimplex(simplex: CandidateSimplex, talkgroup: TalkgroupContact) = DigitalChannel(
        id = StableIds.simplexChannel(simplex.poolId),
        name = simplex.name,
        rxHz = simplex.freqHz,
        txHz = simplex.freqHz,
        power = power,
        colorCode = simplex.colorCode!!,
        timeslot = Timeslot.TS1,
        txTalkgroupId = talkgroup.id,
        provenance = Provenance(simplex.id, simplex.sourceIds),
    )

    companion object {
        val POWER = Power.HIGH
        val BANDWIDTH = Bandwidth.WIDE

        /** DMR simplex transmits to TG 99 on timeslot 1 (ADR-0013). */
        val SIMPLEX_TALKGROUP = TalkgroupContact("tg-simplex-99", "Simplex", 99)
    }
}
