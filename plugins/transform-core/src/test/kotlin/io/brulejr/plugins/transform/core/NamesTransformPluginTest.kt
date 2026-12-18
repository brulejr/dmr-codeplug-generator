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
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.Provenance
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.target.DeviceLimits
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.transform.TransformContext
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/**
 * The Channels transform (`transform-names`) over a made-up codeplug, compared with golden files for two name lengths. On a mismatch
 * the actual output is left in `build/golden-actual/names/`.
 */
class NamesTransformPluginTest {

    private val plugin = NamesTransformPlugin()

    @Test
    fun `it is shown as Channels and keeps its id`() {
        // Renamed from the vague "Names" (#73); recipes refer to it by id, so the id stays.
        plugin.descriptor.name shouldBe "Channels"
        plugin.descriptor.id shouldBe "transform-names"
    }

    private val dmr = CandidateRepeater(
        poolId = 1, callsign = "N0CALL", name = "Sampleton Hilltop", rxHz = 442_112_500, txHz = 447_112_500,
        mode = RepeaterMode.DMR, colorCode = 1, city = "Sampleton", region = "US-VT", country = "US",
    )
    private val fm = CandidateRepeater(
        poolId = 2, callsign = null, name = "Madeup Ridge", rxHz = 146_940_000, txHz = 146_340_000,
        mode = RepeaterMode.FM, city = "Madeup Falls",
    )
    private val simplex = CandidateSimplex(poolId = 3, name = "Calling 146.52", freqHz = 146_520_000, mode = SimplexMode.FM)
    private val candidates: Map<String, Candidate> = listOf(dmr, fm, simplex).associateBy { it.id }

    private val talkgroups = listOf(
        TalkgroupContact("tg-bm-9", "Local", 9),
        TalkgroupContact("tg-bm-3150", "Vermont State Wide", 3150),
        TalkgroupContact("tg-bm-91", "Worldwide", 91),
    )

    private val ir = CodeplugIR(
        settings = RadioSettings("N0CALL", 1234567),
        talkgroups = talkgroups,
        channels = listOf(
            digital(9, Timeslot.TS2),
            digital(3150, Timeslot.TS2),
            digital(91, Timeslot.TS1),
            AnalogChannel(
                StableIds.analogChannel(2), "Madeup Ridge", fm.rxHz, fm.txHz, Power.HIGH, Bandwidth.WIDE,
                provenance = Provenance(fm.id),
            ),
            AnalogChannel(
                StableIds.simplexChannel(3), "Calling 146.52", simplex.freqHz, simplex.freqHz, Power.LOW, Bandwidth.WIDE,
                provenance = Provenance(simplex.id),
            ),
        ),
    )

    private val params = ParameterValues(
        mapOf(
            NamesTransformPlugin.TEMPLATE to "{city} {tg}",
            NamesTransformPlugin.FM_TEMPLATE to "{city} {band} {mode}",
            NamesTransformPlugin.ABBREVIATIONS to "State=St, Wide=Wd",
        ),
    )

    @Test
    fun `names match the golden file with no name limit`() {
        golden(DeviceProfile("generic", "Any radio"), "generic")
    }

    @Test
    fun `names match the golden file for 16-character names`() {
        golden(DeviceProfile("short", "Made Up 16", DeviceLimits(channelNameLength = 16)), "short16")
    }

    @Test
    fun `the defaults name DMR channels by talkgroup and FM channels by repeater`() {
        val (out, _) = run(DeviceProfile("generic", "Any radio"), ParameterValues())
        out.channels.map { it.name } shouldBe listOf("Local", "Vermont State Wide", "Worldwide", "Madeup Ridge", "Calling 146.52")
    }

    @Test
    fun `every placeholder is filled`() {
        val all = ParameterValues(mapOf(NamesTransformPlugin.TEMPLATE to "{name}|{city}|{callsign}|{tg}|{tgnum}|{ts}|{band}|{mode}"))
        val (out, _) = run(DeviceProfile("generic", "Any radio"), all)
        out.channels.first().name shouldBe "Sampleton Hilltop|Sampleton|N0CALL|Local|9|TS2|UHF|DMR"
    }

    @Test
    fun `a template that comes out empty keeps the channel's name`() {
        val (out, _) = run(DeviceProfile("generic", "Any radio"), ParameterValues(mapOf(NamesTransformPlugin.FM_TEMPLATE to "{callsign}")))
        out.channels[3].name shouldBe "Madeup Ridge"
    }

    @Test
    fun `abbreviations replace whole words only, ignoring case`() {
        Abbreviations("wide=Wd, Local=").apply("Statewide WIDE Local Locality") shouldBe "Statewide Wd Locality"
    }

    @Test
    fun `the parameter patterns refuse unknown placeholders and malformed abbreviations`() {
        "{city} {tg}" shouldMatch Regex(NameTemplate.PATTERN)
        Regex(NameTemplate.PATTERN).matches("{town} {tg}") shouldBe false
        Regex(NameTemplate.PATTERN).matches("{tg") shouldBe false
        "Wide=Wd, Local=Lcl" shouldMatch Regex(Abbreviations.PATTERN)
        Regex(Abbreviations.PATTERN).matches("Wide") shouldBe false
        Regex(Abbreviations.PATTERN).matches("=Wd") shouldBe false
    }

    private fun digital(number: Int, timeslot: Timeslot) = DigitalChannel(
        StableIds.digitalChannel(1, number, timeslot), "Sampleton Hilltop TG $number", dmr.rxHz, dmr.txHz, Power.HIGH,
        colorCode = 1, timeslot = timeslot, txTalkgroupId = "tg-bm-$number", provenance = Provenance(dmr.id),
    )

    private fun run(profile: DeviceProfile, values: ParameterValues): Pair<CodeplugIR, List<ReportEntry>> {
        val entries = mutableListOf<ReportEntry>()
        val context = object : TransformContext {
            override val deviceProfile = profile
            override val report = ReportSink { entries += it }
            override fun candidate(id: String) = candidates[id]
        }
        return plugin.apply(ir, values, context) to entries
    }

    private fun golden(profile: DeviceProfile, name: String) {
        val (out, entries) = run(profile, params)
        val actual = ir.channels.zip(out.channels).joinToString("") { (before, after) -> "${before.id} | ${before.name} -> ${after.name}\n" } +
            entries.joinToString("") { "${it.severity} ${it.stage} ${it.code} ${it.subject}: ${it.detail}\n" }
        val expected = javaClass.getResource("/golden/names/$name.txt")?.readText()
        if (actual != expected) {
            val dir = Path.of("build", "golden-actual", "names").also(Files::createDirectories)
            Files.writeString(dir.resolve("$name.txt"), actual)
        }
        actual shouldBe expected
    }
}
