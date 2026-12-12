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

import io.brulejr.pluginapi.candidate.CandidateRepeater
import io.brulejr.pluginapi.candidate.CandidateSet
import io.brulejr.pluginapi.candidate.CandidateSimplex
import io.brulejr.pluginapi.candidate.CandidateTalkgroup
import io.brulejr.pluginapi.candidate.TalkgroupPlanEntry
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

/** Step 1g: the M1 expansion rules of ADR-0013, on made-up candidates. */
class ExpanderTest {

    private val settings = RadioSettings("N0CALL", 1234567)
    private val local = CandidateTalkgroup("BrandMeister", 9, "Local")
    private val worldwide = CandidateTalkgroup("BrandMeister", 91, "Worldwide")
    private val unnamed = CandidateTalkgroup("BrandMeister", 3100)

    private fun dmr(id: Long, name: String, vararg plan: Pair<CandidateTalkgroup, Timeslot>, rx: Long = 442_000_000) = CandidateRepeater(
        poolId = id, callsign = "N0CALL", name = name, rxHz = rx, txHz = rx + 5_000_000, mode = RepeaterMode.DMR, colorCode = 1,
        talkgroupPlan = plan.map { TalkgroupPlanEntry(it.first.id, it.second) },
    )

    private fun expand(set: CandidateSet) = Expander("Test zone", settings).expand(set)

    @Test
    fun `a DMR repeater gives one channel per talkgroup and timeslot of its plan`() {
        val result = expand(CandidateSet(listOf(dmr(1, "Hill", local to Timeslot.TS2, worldwide to Timeslot.TS1, unnamed to Timeslot.TS2)), talkgroups = listOf(local, worldwide, unnamed)))

        val channels = result.ir.channels.map { it.shouldBeInstanceOf<DigitalChannel>() }
        channels.map { it.name } shouldContainExactly listOf("Hill Local", "Hill TG 3100", "Hill Worldwide")
        channels.map { it.timeslot } shouldContainExactly listOf(Timeslot.TS2, Timeslot.TS2, Timeslot.TS1)
        channels.all { it.colorCode == 1 && it.power == Power.HIGH && it.rxGroupListId == channels[0].rxGroupListId } shouldBe true
        channels.map { it.txTalkgroupId } shouldContainExactly listOf(local.id, unnamed.id, worldwide.id)
        channels.first().provenance!!.candidateId shouldBe "repeater-1"
        result.ir.talkgroups.map { it.number } shouldContainExactly listOf(9, 91, 3100)
        result.report.shouldBeEmpty()
    }

    @Test
    fun `a DMR repeater without a plan gives no channel and a warning`() {
        val result = expand(CandidateSet(listOf(dmr(2, "Bare"))))

        result.ir.channels.shouldBeEmpty()
        result.report.map { it.code } shouldContainExactly listOf("NO_TALKGROUP_PLAN", "NO_CHANNELS")
        result.ir.zones.shouldBeEmpty()
    }

    @Test
    fun `an FM repeater gives one wide analog channel with its tones, a mixed one both kinds`() {
        val fm = CandidateRepeater(
            poolId = 3, callsign = null, name = "Valley", rxHz = 146_940_000, txHz = 146_340_000, mode = RepeaterMode.FM,
            rxTone = Tone.Ctcss(1000), txTone = Tone.Ctcss(1000),
        )
        val mixed = CandidateRepeater(
            poolId = 4, callsign = null, name = "Lake", rxHz = 443_450_000, txHz = 448_450_000, mode = RepeaterMode.MIXED,
            colorCode = 3, txTone = Tone.Dcs(23), talkgroupPlan = listOf(TalkgroupPlanEntry(local.id, Timeslot.TS2)),
        )

        val result = expand(CandidateSet(listOf(fm, mixed), talkgroups = listOf(local)))

        result.ir.channels.map { it.name } shouldContainExactly listOf("Lake FM", "Lake Local", "Valley")
        val valley = result.ir.channels.last().shouldBeInstanceOf<AnalogChannel>()
        valley.bandwidth shouldBe Bandwidth.WIDE
        valley.rxTone shouldBe Tone.Ctcss(1000)
        result.ir.channels.first().shouldBeInstanceOf<AnalogChannel>().txTone shouldBe Tone.Dcs(23)
        result.ir.channels[1].shouldBeInstanceOf<DigitalChannel>().colorCode shouldBe 3
    }

    @Test
    fun `simplex rows give one channel each, DMR on TS1 to TG 99`() {
        val fm = CandidateSimplex(poolId = 5, name = "Calling", freqHz = 146_520_000, mode = SimplexMode.FM)
        val dmrSimplex = CandidateSimplex(poolId = 6, name = "DMR Simplex", freqHz = 441_000_000, mode = SimplexMode.DMR, colorCode = 1)

        val result = expand(CandidateSet(simplex = listOf(fm, dmrSimplex)))

        val calling = result.ir.channels.first { it.name == "Calling" }.shouldBeInstanceOf<AnalogChannel>()
        calling.rxHz shouldBe 146_520_000
        calling.txHz shouldBe 146_520_000
        val digital = result.ir.channels.first { it.name == "DMR Simplex" }.shouldBeInstanceOf<DigitalChannel>()
        digital.timeslot shouldBe Timeslot.TS1
        digital.colorCode shouldBe 1
        result.ir.talkgroups.single().number shouldBe 99
        digital.txTalkgroupId shouldBe result.ir.talkgroups.single().id
    }

    @Test
    fun `repeaters with the same talkgroups share one RX group list`() {
        val a = dmr(7, "Alpha", local to Timeslot.TS2, worldwide to Timeslot.TS1)
        val b = dmr(8, "Bravo", worldwide to Timeslot.TS1, local to Timeslot.TS2, rx = 443_000_000)
        val c = dmr(9, "Charlie", local to Timeslot.TS2, rx = 444_000_000)

        val result = expand(CandidateSet(listOf(a, b, c), talkgroups = listOf(local, worldwide)))

        result.ir.rxGroupLists shouldHaveSize 2
        result.ir.rxGroupLists.first().name shouldBe "Alpha"
        val lists = result.ir.channels.map { (it as DigitalChannel).rxGroupListId }.toSet()
        lists shouldHaveSize 2
    }

    @Test
    fun `one zone named after the recipe holds every channel, by name then frequency`() {
        val high = dmr(10, "Same", local to Timeslot.TS2, rx = 449_000_000)
        val low = dmr(11, "Same", local to Timeslot.TS2, rx = 441_000_000)
        val first = CandidateSimplex(poolId = 12, name = "Able", freqHz = 146_550_000, mode = SimplexMode.FM)

        val result = expand(CandidateSet(listOf(high, low), listOf(first), listOf(local)))

        val zone = result.ir.zones.single()
        zone.name shouldBe "Test zone"
        zone.channelIds shouldContainExactly result.ir.channels.map { it.id }
        result.ir.channels.map { it.name to it.rxHz } shouldContainExactly listOf(
            "Able" to 146_550_000L, "Same Local" to 441_000_000L, "Same Local" to 449_000_000L,
        )
        result.ir.settings shouldBe settings
    }
}
