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

import io.brulejr.pluginapi.candidate.Candidate
import io.brulejr.pluginapi.candidate.CandidateRepeater
import io.brulejr.pluginapi.candidate.CandidateSimplex
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.Provenance
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.ir.ScanList
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.transform.TransformContext
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test

class OrderTransformPluginTest {

    private val plugin = OrderTransformPlugin()
    private val hill = CandidateRepeater(1, "N0CALL", "Hill", 442_000_000, 447_000_000, RepeaterMode.DMR, colorCode = 1)
    private val valley = CandidateRepeater(2, "N1CALL", "Valley", 146_940_000, 146_340_000, RepeaterMode.FM)
    private val calling = CandidateSimplex(3, "Calling", 146_520_000, SimplexMode.FM)
    private val candidates: Map<String, Candidate> = listOf(hill, valley, calling).associateBy { it.id }

    private fun dmr(id: String, tg: Int, ts: Timeslot) = DigitalChannel(
        id, "TG $tg", hill.rxHz, hill.txHz, Power.HIGH, colorCode = 1, timeslot = ts, txTalkgroupId = "tg-$tg", provenance = Provenance(hill.id),
    )

    private val channels: List<Channel> = listOf(
        AnalogChannel("sx", "Calling", calling.freqHz, calling.freqHz, Power.LOW, Bandwidth.WIDE, provenance = Provenance(calling.id)),
        dmr("c3150", 3150, Timeslot.TS2),
        AnalogChannel("fm", "Valley", valley.rxHz, valley.txHz, Power.HIGH, Bandwidth.WIDE, provenance = Provenance(valley.id)),
        dmr("c91", 91, Timeslot.TS1),
        dmr("c9", 9, Timeslot.TS2),
    )

    private val ir = CodeplugIR(
        settings = RadioSettings("N0CALL", 1234567),
        channels = channels,
        talkgroups = listOf(TalkgroupContact("tg-9", "Local", 9), TalkgroupContact("tg-91", "Worldwide", 91), TalkgroupContact("tg-3150", "Vermont", 3150)),
        zones = listOf(
            Zone("z-simplex", "Simplex", listOf("sx")),
            Zone("z-vt", "VT Sampleton", listOf("c3150", "fm", "c91", "c9")),
            Zone("z-nh", "NH Madeup", listOf("c91")),
        ),
        scanLists = listOf(ScanList("s-simplex", "Simplex", listOf("sx")), ScanList("s-vt", "VT Sampleton", listOf("c3150", "fm", "c91", "c9"))),
    )

    private val context = object : TransformContext {
        override val deviceProfile = DeviceProfile("generic", "Any radio")
        override val report = ReportSink { }
        override fun candidate(id: String) = candidates[id]
    }

    @Test
    fun `by default zones go by name with simplex last, and channels by talkgroup number`() {
        val out = plugin.apply(ir, ParameterValues(), context)
        out.zones.map { it.name } shouldContainExactly listOf("NH Madeup", "VT Sampleton", "Simplex")
        out.zones[1].channelIds shouldContainExactly listOf("c9", "c91", "c3150", "fm")
        out.scanLists.map { it.name } shouldContainExactly listOf("VT Sampleton", "Simplex")
        out.scanLists[0].channelIds shouldContainExactly listOf("c9", "c91", "c3150", "fm")
        // The channel list follows the zones, each channel once.
        out.channels.map { it.id } shouldContainExactly listOf("c91", "c9", "c3150", "fm", "sx")
    }

    @Test
    fun `channels by timeslot, zones as made, simplex where it was`() {
        val params = ParameterValues(mapOf(OrderTransformPlugin.CHANNELS to "timeslot", OrderTransformPlugin.ZONES to "keep", OrderTransformPlugin.SIMPLEX_LAST to false))
        val out = plugin.apply(ir, params, context)
        out.zones.map { it.name } shouldContainExactly listOf("Simplex", "VT Sampleton", "NH Madeup")
        out.zones[1].channelIds shouldContainExactly listOf("c91", "c9", "c3150", "fm")
    }

    @Test
    fun `channels by name or frequency`() {
        plugin.apply(ir, ParameterValues(mapOf(OrderTransformPlugin.CHANNELS to "name")), context).zones[1].channelIds shouldContainExactly
            listOf("c3150", "c9", "c91", "fm")
        plugin.apply(ir, ParameterValues(mapOf(OrderTransformPlugin.CHANNELS to "frequency")), context).zones[1].channelIds shouldContainExactly
            listOf("fm", "c9", "c91", "c3150")
    }
}
