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
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.ChannelNameScope
import io.brulejr.pluginapi.target.DeviceLimits
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.transform.TransformContext
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldEndWith
import org.junit.jupiter.api.Test

/** The Channels transform's zone suffix (ADR-0052, step 17a). */
class ZoneSuffixTest {

    private val plugin = NamesTransformPlugin()

    private val hill = repeater(1, "Hill", "Brookline")
    private val ridge = repeater(2, "Ridge", "Burke")
    private val simplex = CandidateSimplex(poolId = 3, name = "Calling 146.52", freqHz = 146_520_000, mode = SimplexMode.FM)
    private val candidates: Map<String, Candidate> = listOf(hill, ridge, simplex).associateBy { it.id }

    private val parrotHill = digital(hill)
    private val parrotRidge = digital(ridge)
    private val calling = AnalogChannel(
        StableIds.simplexChannel(3), "Calling 146.52", simplex.freqHz, simplex.freqHz, Power.LOW, Bandwidth.WIDE,
        provenance = Provenance(simplex.id),
    )
    private val loose = AnalogChannel(StableIds.simplexChannel(4), "Loose", 146_550_000, 146_550_000, Power.LOW, Bandwidth.WIDE)

    private val ir = CodeplugIR(
        settings = RadioSettings("N0CALL", 1234567),
        talkgroups = listOf(TalkgroupContact("tg-bm-9990", "Parrot", 9990)),
        channels = listOf(parrotHill, parrotRidge, calling, loose),
        zones = listOf(
            Zone("zone-nh-brookline", "NH BrkMtn", listOf(parrotHill.id)),
            Zone("zone-vt-burke", "VT Burke", listOf(parrotRidge.id, parrotHill.id)),
            Zone("zone-simplex", "Simplex", listOf(calling.id)),
        ),
    )

    private val cps = profile(ChannelNameScope.CODEPLUG, 16)

    @Test
    fun `off by default, the names are those of the transform without a suffix`() {
        val (out, entries) = run(cps, ParameterValues())
        out.channels.map { it.name } shouldContainExactly listOf("Parrot", "Parrot", "Calling 146.52", "Loose")
        entries.map { it.code } shouldNotContain "SUFFIX"
        run(cps, suffix("off")).first shouldBe out
    }

    @Test
    fun `on radios that need unique names, every channel in a zone ends in its first zone's code`() {
        val (out, entries) = run(cps, suffix("unique"))
        out.channels.map { it.name } shouldContainExactly listOf("Parrot NHBRM", "Parrot VTBRK", "Cll 146.52 SMPLX", "Loose")
        entries.single { it.code == "SUFFIX" }.detail shouldBe "zone codes added to 3 channels"
        entries.single { it.code == "SUFFIX_NO_ZONE" }.let {
            it.severity shouldBe Severity.WARN
            it.detail shouldBe "1 channel in no zone have no zone code"
        }
    }

    @Test
    fun `on radios that need unique names leaves radios that link by id or zone alone`() {
        listOf(ChannelNameScope.ANY, ChannelNameScope.ZONE).forEach { scope ->
            val (out, entries) = run(profile(scope, 16), suffix("unique"))
            out.channels.map { it.name } shouldContainExactly listOf("Parrot", "Parrot", "Calling 146.52", "Loose")
            entries.map { it.code } shouldNotContain "SUFFIX"
        }
    }

    @Test
    fun `on every radio adds the codes everywhere, unshortened without a limit`() {
        val (out, _) = run(DeviceProfile("none", "No radio"), suffix("always"))
        out.channels.map { it.name } shouldContainExactly listOf("Parrot NHBRM", "Parrot VTBRK", "Calling 146.52 SMPLX", "Loose")
    }

    @Test
    fun `a long name is shortened to leave its code whole, and the shortening reported`() {
        val values = ParameterValues(mapOf(NamesTransformPlugin.TEMPLATE to "{city} Statewide {tg}", NamesTransformPlugin.SUFFIX to "unique"))
        val (out, entries) = run(cps, values)
        out.channels.take(2).forEach {
            it.name.length shouldBe 16
        }
        out.channels[0].name shouldEndWith " NHBRM"
        out.channels[1].name shouldEndWith " VTBRK"
        entries.filter { it.code == "NAME_SHORTENED" }.map { it.subject } shouldContain "Brookline Statewide Parrot"
    }

    @Test
    fun `names too short for a code get none, with a warning`() {
        val (out, entries) = run(profile(ChannelNameScope.CODEPLUG, 9), suffix("unique"))
        out.channels.map { it.name } shouldContainExactly listOf("Parrot", "Parrot", "Calling 146.52", "Loose")
        entries.single { it.code == "SUFFIX_NO_ROOM" }.severity shouldBe Severity.WARN
        entries.map { it.code } shouldNotContain "SUFFIX"
    }

    @Test
    fun `pinned codes are used and reported, and a pin for no zone is reported`() {
        val values = ParameterValues(
            mapOf(NamesTransformPlugin.SUFFIX to "unique", NamesTransformPlugin.ZONE_CODES to "# mine\nvt burke => brk\nGone => GONE"),
        )
        val (out, entries) = run(cps, values)
        out.channels[1].name shouldBe "Parrot BRK"
        entries.single { it.code == "ZONE_CODE" }.let {
            it.subject shouldBe "VT Burke"
            it.detail shouldBe "zone code \"BRK\", pinned on line 2"
        }
        entries.single { it.code == "ZONE_CODE_UNUSED" }.subject shouldBe "line 3: Gone => GONE"
    }

    @Test
    fun `a zone that cannot have its first choice is reported with the code it got`() {
        val twin = ir.copy(zones = ir.zones + Zone("zone-nh-brk2", "NH BrkMtn", emptyList()))
        val entries = run(cps, suffix("unique"), twin).second.filter { it.code == "ZONE_CODE" }
        entries.single().detail shouldBe "zone code \"${ZoneCodes.candidates("NH BrkMtn")[1]}\", as \"NHBRM\" is another zone's"
    }

    @Test
    fun `bad zone codes are refused when saved, naming the line, beside bad rules`() {
        plugin.check(ParameterValues(mapOf(NamesTransformPlugin.ZONE_CODES to "Boston => BOS\nConcord BOS"))) shouldBe
            mapOf(NamesTransformPlugin.ZONE_CODES to "line 2: has no =>, as in zone name => CODE")
        plugin.check(ParameterValues(mapOf(NamesTransformPlugin.ZONE_CODES to "Boston => TOOLONG", NamesTransformPlugin.RULES to "x"))).keys shouldBe
            setOf(NamesTransformPlugin.ZONE_CODES, NamesTransformPlugin.RULES)
        plugin.check(ParameterValues(mapOf(NamesTransformPlugin.ZONE_CODES to "Boston => BOS"))) shouldBe emptyMap()
    }

    @Test
    fun `the suffix and the pinned codes are parameters, off by default`() {
        val specs = plugin.descriptor.parameters.associateBy { it.key }
        specs.getValue(NamesTransformPlugin.SUFFIX).default shouldBe "off"
        specs.getValue(NamesTransformPlugin.SUFFIX).label shouldBe "Zone suffix"
        specs.getValue(NamesTransformPlugin.ZONE_CODES).label shouldBe "Zone codes"
        plugin.descriptor.version shouldBe "1.2.0"
    }

    @Test
    fun `with radios listed, only those targets get the codes`() {
        val values = ParameterValues(mapOf(NamesTransformPlugin.SUFFIX to "unique", NamesTransformPlugin.SUFFIX_TARGETS to "target-dm32uv-cps"))
        run(cps, values, runsFor = "target-dm32uv-cps/dm32uv").first.channels[0].name shouldBe "Parrot NHBRM"
        run(cps, values, runsFor = "target-anytone-cps/gd168").first.channels[0].name shouldBe "Parrot"
        run(cps, values).first.channels[0].name shouldBe "Parrot"

        val exact = ParameterValues(
            mapOf(NamesTransformPlugin.SUFFIX to "always", NamesTransformPlugin.SUFFIX_TARGETS to " target-qdmr/qdmr-generic , target-dm32uv-cps/dm32uv "),
        )
        run(cps, exact, runsFor = "target-dm32uv-cps/dm32uv").first.channels[0].name shouldBe "Parrot NHBRM"
        run(cps, exact, runsFor = "target-qdmr/dm32uv").first.channels[0].name shouldBe "Parrot"
        run(cps, exact, runsFor = "target-qdmr/qdmr-generic").first.channels[0].name shouldBe "Parrot NHBRM"
    }

    @Test
    fun `listing a radio never turns the suffix on where the mode leaves it off`() {
        val values = ParameterValues(mapOf(NamesTransformPlugin.SUFFIX to "unique", NamesTransformPlugin.SUFFIX_TARGETS to "target-qdmr"))
        run(profile(ChannelNameScope.ANY, 16), values, runsFor = "target-qdmr/dm32uv").first.channels[0].name shouldBe "Parrot"
    }

    @Test
    fun `the radios field takes targets by commas in plugin-id form`() {
        val pattern = Regex(NamesTransformPlugin.TARGETS_PATTERN)
        listOf("", "target-dm32uv-cps", "target-dm32uv-cps/dm32uv, target-anytone-cps/gd168", " target-qdmr ").forEach {
            pattern.matches(it) shouldBe true
        }
        listOf("DM-32UV", "target-dm32uv-cps/", "a//b", "target-qdmr,,x", "target qdmr").forEach {
            pattern.matches(it) shouldBe false
        }
    }

    private fun suffix(mode: String) = ParameterValues(mapOf(NamesTransformPlugin.SUFFIX to mode))

    private fun profile(scope: ChannelNameScope, length: Int) =
        DeviceProfile("made-up", "Made Up $length", DeviceLimits(channelNameLength = length), channelNames = scope)

    private fun repeater(poolId: Long, name: String, city: String) = CandidateRepeater(
        poolId = poolId, callsign = "N${poolId}CALL", name = name, rxHz = 442_112_500 + poolId * 25_000, txHz = 447_112_500 + poolId * 25_000,
        mode = RepeaterMode.DMR, colorCode = 1, city = city, region = "US-NH", country = "US",
    )

    private fun digital(repeater: CandidateRepeater) = DigitalChannel(
        StableIds.digitalChannel(repeater.poolId, 9990, Timeslot.TS2), "${repeater.name} TG 9990", repeater.rxHz, repeater.txHz, Power.HIGH,
        colorCode = 1, timeslot = Timeslot.TS2, txTalkgroupId = "tg-bm-9990", provenance = Provenance(repeater.id),
    )

    private fun run(
        profile: DeviceProfile,
        values: ParameterValues,
        input: CodeplugIR = ir,
        runsFor: String? = null,
    ): Pair<CodeplugIR, List<ReportEntry>> {
        val entries = mutableListOf<ReportEntry>()
        val context = object : TransformContext {
            override val deviceProfile = profile
            override val target = runsFor
            override val report = ReportSink { entries += it }
            override fun candidate(id: String) = candidates[id]
        }
        return plugin.apply(input, values, context) to entries
    }
}
