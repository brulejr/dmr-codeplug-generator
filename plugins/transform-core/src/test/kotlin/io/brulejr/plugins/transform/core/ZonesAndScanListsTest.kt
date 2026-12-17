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

import io.brulejr.pluginapi.StableIds
import io.brulejr.pluginapi.candidate.Candidate
import io.brulejr.pluginapi.candidate.CandidateRepeater
import io.brulejr.pluginapi.candidate.CandidateSimplex
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.Provenance
import io.brulejr.pluginapi.ir.RadioSettings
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
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * The Zones transform in each mode, compared with golden files, and the Scan lists transform after it. On a
 * mismatch the actual output is left in `build/golden-actual/zones/`.
 */
class ZonesAndScanListsTest {

    private val zones = ZonesTransformPlugin()
    private val scanLists = ScanListsTransformPlugin()

    /** Two repeaters in one made-up town, one in another state, one without a city, and two simplex channels. */
    private val repeaters = listOf(
        CandidateRepeater(1, "N0CALL", "Sampleton Hilltop", 442_112_500, 447_112_500, RepeaterMode.DMR, colorCode = 1,
            city = "Sampleton", region = "US-VT", country = "US", network = "BrandMeister"),
        CandidateRepeater(2, "N1CALL", "Sampleton Valley", 145_190_000, 144_590_000, RepeaterMode.FM,
            city = "Sampleton", region = "US-VT", country = "US"),
        CandidateRepeater(3, "N2CALL", "Madeup Lake", 443_450_000, 448_450_000, RepeaterMode.DMR, colorCode = 3,
            city = "Madeup Falls", region = "US-NH", country = "US", network = "TGIF"),
        CandidateRepeater(4, null, "Nowhere Peak", 444_100_000, 449_100_000, RepeaterMode.DMR, colorCode = 2,
            region = "US-NH", country = "US"),
    )
    private val simplex = listOf(
        CandidateSimplex(5, "Calling 146.52", 146_520_000, SimplexMode.FM),
        CandidateSimplex(6, "DMR Simplex 441", 441_000_000, SimplexMode.DMR, colorCode = 1),
    )
    private val candidates: Map<String, Candidate> = (repeaters + simplex).associateBy { it.id }

    private val ir: CodeplugIR = run {
        val channels = listOf<Channel>(
            digital(repeaters[0], 9, Timeslot.TS2), digital(repeaters[0], 3150, Timeslot.TS2),
            analog(StableIds.analogChannel(2), repeaters[1].name, repeaters[1].rxHz, repeaters[1].txHz, repeaters[1].id),
            digital(repeaters[2], 9, Timeslot.TS2),
            digital(repeaters[3], 9, Timeslot.TS1),
            analog(StableIds.simplexChannel(5), simplex[0].name, simplex[0].freqHz, simplex[0].freqHz, simplex[0].id),
            DigitalChannel(StableIds.simplexChannel(6), simplex[1].name, simplex[1].freqHz, simplex[1].freqHz, Power.LOW,
                colorCode = 1, timeslot = Timeslot.TS1, txTalkgroupId = "tg-99", provenance = Provenance(simplex[1].id)),
        )
        CodeplugIR(
            settings = RadioSettings("N0CALL", 1234567),
            channels = channels,
            zones = listOf(Zone(StableIds.zone("Made Up Recipe"), "Made Up Recipe", channels.map { it.id })),
            talkgroups = listOf(TalkgroupContact("tg-9", "Local", 9), TalkgroupContact("tg-3150", "Vermont", 3150), TalkgroupContact("tg-99", "Simplex", 99)),
        )
    }

    private val context = object : TransformContext {
        override val deviceProfile = DeviceProfile("generic", "Any radio")
        override val report = ReportSink { }
        override fun candidate(id: String) = candidates[id]
    }

    @ParameterizedTest
    @ValueSource(strings = ["site", "city", "region", "network", "band", "one"])
    fun `zones match the golden file for each mode`(mode: String) {
        val out = zones.apply(ir, ParameterValues(mapOf(ZonesTransformPlugin.BY to mode)), context)
        val actual = out.zones.joinToString("") { zone -> "${zone.id} | ${zone.name}: ${zone.channelIds.joinToString(", ")}\n" }
        val expected = javaClass.getResource("/golden/zones/$mode.txt")?.readText()
        if (actual != expected) {
            val dir = Path.of("build", "golden-actual", "zones").also(Files::createDirectories)
            Files.writeString(dir.resolve("$mode.txt"), actual)
        }
        actual shouldBe expected
        out.zones.flatMap { it.channelIds }.sorted() shouldBe ir.channels.map { it.id }.sorted()
    }

    @Test
    fun `names that differ only in case or punctuation are one zone`() {
        // The pool spells one town two ways; both would make the id zone-vt-sampleton.
        val spelled = candidates + (repeaters[1].id to repeaters[1].copy(city = "SAMPLETON,"))
        val ctx = object : TransformContext by context {
            override fun candidate(id: String) = spelled[id]
        }
        for (mode in listOf("site", "city")) {
            val out = zones.apply(ir, ParameterValues(mapOf(ZonesTransformPlugin.BY to mode)), ctx)
            out.zones.map { it.id }.distinct() shouldBe out.zones.map { it.id }
            val sampleton = out.zones.single { "sampleton" in it.id }
            sampleton.name shouldBe if (mode == "site") "VT Sampleton" else "Sampleton"
            sampleton.channelIds shouldBe ir.channels.take(3).map { it.id }
        }
    }

    @Test
    fun `the simplex zone can be renamed`() {
        val out = zones.apply(ir, ParameterValues(mapOf(ZonesTransformPlugin.SIMPLEX_ZONE to "Direct")), context)
        out.zones.last().name shouldBe "Direct"
    }

    @Test
    fun `each channel scans its zone's list`() {
        val zoned = zones.apply(ir, ParameterValues(), context)
        val out = scanLists.apply(zoned, ParameterValues(), context)
        out.scanLists.map { it.name } shouldBe zoned.zones.map { it.name }
        out.scanLists.map { it.channelIds } shouldBe zoned.zones.map { it.channelIds }
        val listOfChannel = out.channels.associate { it.id to it.scanListId }
        zoned.zones.forEach { zone ->
            zone.channelIds.forEach { listOfChannel[it] shouldBe StableIds.scanList(zone.name) }
        }
    }

    @Test
    fun `no scan lists clears every list and every channel's reference`() {
        val withLists = scanLists.apply(zones.apply(ir, ParameterValues(), context), ParameterValues(), context)
        val out = scanLists.apply(withLists, ParameterValues(mapOf(ScanListsTransformPlugin.MODE to "none")), context)
        out.scanLists.shouldBeEmpty()
        out.channels.mapNotNull { it.scanListId }.shouldBeEmpty()
    }

    private fun digital(repeater: CandidateRepeater, tg: Int, timeslot: Timeslot) = DigitalChannel(
        StableIds.digitalChannel(repeater.poolId, tg, timeslot), "${repeater.name} $tg", repeater.rxHz, repeater.txHz, Power.HIGH,
        colorCode = repeater.colorCode!!, timeslot = timeslot, txTalkgroupId = "tg-$tg", provenance = Provenance(repeater.id),
    )

    private fun analog(id: String, name: String, rx: Long, tx: Long, candidateId: String) =
        AnalogChannel(id, name, rx, tx, Power.HIGH, Bandwidth.WIDE, provenance = Provenance(candidateId))
}
