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
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.DeviceLimits
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.transform.TransformContext
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test

/** Step 14a: pattern renames in the Zones and Channels transforms (ADR-0049). */
class PatternRenamesTest {

    private val zones = ZonesTransformPlugin()
    private val names = NamesTransformPlugin()
    private val scanLists = ScanListsTransformPlugin()

    /** A DMR and an FM repeater in made-up Vermont towns, a DMR one in New Hampshire, and an FM simplex channel. */
    private val hill = CandidateRepeater(1, "N0CALL", "Sampleton Hilltop", 442_112_500, 447_112_500, RepeaterMode.DMR, colorCode = 1,
        city = "Sampleton", region = "US-VT", country = "US", network = "BrandMeister")
    private val valley = CandidateRepeater(2, "N1CALL", "Mount Valley", 145_190_000, 144_590_000, RepeaterMode.FM,
        city = "Testville", region = "US-VT", country = "US")
    private val lake = CandidateRepeater(3, "N2CALL", "Madeup Lake", 443_450_000, 448_450_000, RepeaterMode.DMR, colorCode = 3,
        city = "Madeup Falls", region = "US-NH", country = "US", network = "TGIF")
    private val calling = CandidateSimplex(4, "Calling Parrot 146.52", 146_520_000, SimplexMode.FM)
    private val candidates: Map<String, Candidate> = listOf(hill, valley, lake, calling).associateBy { it.id }

    private val ir: CodeplugIR = run {
        val channels = listOf<Channel>(
            digital(hill, 9), digital(hill, 3150),
            AnalogChannel(StableIds.analogChannel(2), valley.name, valley.rxHz, valley.txHz, Power.HIGH, Bandwidth.WIDE, provenance = Provenance(valley.id)),
            digital(lake, 9),
            AnalogChannel(StableIds.simplexChannel(4), calling.name, calling.freqHz, calling.freqHz, Power.LOW, Bandwidth.WIDE,
                provenance = Provenance(calling.id)),
        )
        CodeplugIR(
            settings = RadioSettings("N0CALL", 1234567),
            channels = channels,
            zones = listOf(Zone(StableIds.zone("Made Up"), "Made Up", channels.map { it.id })),
            talkgroups = listOf(TalkgroupContact("tg-9", "Local Parrot", 9), TalkgroupContact("tg-3150", "Vermont", 3150)),
        )
    }

    private val entries = mutableListOf<ReportEntry>()

    private fun context(profile: DeviceProfile = DeviceProfile("generic", "Any radio")) = object : TransformContext {
        override val deviceProfile = profile
        override val report = ReportSink { entries += it }
        override fun candidate(id: String) = candidates[id]
    }

    private fun zoned(rules: String? = null): CodeplugIR =
        zones.apply(ir, ParameterValues(listOfNotNull(rules?.let { ZonesTransformPlugin.RULES to it }).toMap()), context())

    private fun named(rules: String, input: CodeplugIR = zoned(), profile: DeviceProfile = DeviceProfile("generic", "Any radio")): CodeplugIR =
        names.apply(input, ParameterValues(mapOf(NamesTransformPlugin.TEMPLATE to "{tg}", NamesTransformPlugin.RULES to rules)), context(profile))

    private fun nameOf(ir: CodeplugIR, id: String) = ir.channels.single { it.id == id }.name

    // The rules themselves.

    @Test
    fun `rules run in order, each on the result before, with groups, case and comments`() {
        val rules = RenameRules.parse(
            """
            # Region last
            ^(\w+) (.*)$ => $2 $1
            (?i)SAMPLETON => Spl

              Hilltop =>
            """.trimIndent(),
            limits = false,
        )
        rules.rules.map { it.line } shouldContainExactly listOf(2, 3, 5)
        val run = rules.start(ReportSink { entries += it }, "test", "zone")
        run.rename("VT Sampleton Hilltop") shouldBe "Spl VT"
        run.rename("Other") shouldBe "Other"
    }

    @Test
    fun `limits before the separator give a mode and a zone pattern`() {
        val (fm, zone, both, none) = RenameRules.parse("FM :: a => b\n^VT :: a => b\ndmr ^(NH|VT) Mt :: a => b\na::b => c", limits = true).rules
        (fm.mode to fm.zones) shouldBe (RenameRule.Mode.FM to null)
        (zone.mode to zone.zones?.pattern) shouldBe (null to "^VT")
        (both.mode to both.zones?.pattern) shouldBe (RenameRule.Mode.DMR to "^(NH|VT) Mt")
        (none.zones?.pattern to none.pattern.pattern) shouldBe ("a" to "b")
        fm.appliesTo(digital = false, zoneNames = emptyList()) shouldBe true
        fm.appliesTo(digital = true, zoneNames = emptyList()) shouldBe false
        zone.appliesTo(digital = true, zoneNames = listOf("NH Lake", "VT Hill")) shouldBe true
        zone.appliesTo(digital = true, zoneNames = emptyList()) shouldBe false
    }

    @Test
    fun `bad lines are refused, naming the line`() {
        fun problem(text: String, limits: Boolean = true) = RenameRules.problem(text, limits)!!
        problem("# fine\nMount Mt") shouldBe "line 2: has no =>, as in pattern => replacement"
        problem("(Mount => Mt") shouldStartWith "line 1: the pattern does not compile"
        problem("Mount => $1") shouldStartWith "line 1: the replacement refers to a group the pattern does not have"
        problem("(?<peak>Mount) => \${hill}") shouldStartWith "line 1: the replacement is not valid"
        problem("FM (VT :: Mount => Mt") shouldStartWith "line 1: the zone pattern does not compile"
        problem(" => Mt") shouldBe "line 1: has no pattern before =>"
        problem("^VT :: Mount => Mt", limits = false) shouldBe "line 1: only channel rules take limits before ::"
        RenameRules.problem("(Mount) (Peak) => $2 $1 \\$", limits = true) shouldBe null
        RenameRules.problem(null, limits = true) shouldBe null
    }

    @Test
    fun `both transformers check their rules when saved`() {
        zones.check(ParameterValues(mapOf(ZonesTransformPlugin.RULES to "Mount => Mt\n(x"))).getValue(ZonesTransformPlugin.RULES) shouldStartWith "line 2:"
        names.check(ParameterValues(mapOf(NamesTransformPlugin.RULES to "FM (x :: a => b"))).getValue(NamesTransformPlugin.RULES) shouldStartWith "line 1:"
        zones.check(ParameterValues(mapOf(ZonesTransformPlugin.RULES to "Mount => Mt"))).shouldBeEmpty()
        names.check(ParameterValues()).shouldBeEmpty()
    }

    // Zones.

    @Test
    fun `zone rules rename zones, which keep their ids and channels, and scan lists take the new names`() {
        val before = zoned()
        val after = zoned("^VT (.*) => $1 Vermont\nFalls => Fls")
        after.zones.map { it.id } shouldBe before.zones.map { it.id }
        after.zones.map { it.channelIds } shouldBe before.zones.map { it.channelIds }
        after.zones.map { it.name } shouldBe listOf("Sampleton Vermont", "Testville Vermont", "NH Madeup Fls", "Simplex")
        scanLists.apply(after, ParameterValues(), context()).scanLists.map { it.name } shouldBe after.zones.map { it.name }
    }

    @Test
    fun `each zone rule is reported once, with unused rules and clashes`() {
        zoned("^VT .* => Vermont\nNowhere => Here\n^Simplex$ =>")
        val zoneEntries = entries.map { "${it.severity} ${it.stage} ${it.code} ${it.subject}: ${it.detail}" }
        zoneEntries shouldContainExactly listOf(
            "WARN transform:transform-zones RENAME_EMPTY Simplex: the rules leave this zone's name empty, so it keeps it",
            "INFO transform:transform-zones RENAME_RULE line 1: ^VT .* => Vermont: matched 2 zones",
            "WARN transform:transform-zones RENAME_UNUSED line 2: Nowhere => Here: matched no zone",
            "INFO transform:transform-zones RENAME_RULE line 3: ^Simplex$ =>: matched 1 zone",
            "INFO transform:transform-zones RENAME_ZONE_CLASH Vermont: 2 zones have this name; they stay separate zones",
        )
    }

    @Test
    fun `zones renamed alike stay two zones`() {
        val out = zoned("^VT .* => Vermont")
        out.zones.filter { it.name == "Vermont" }.map { it.id } shouldBe listOf(StableIds.zone("VT Sampleton"), StableIds.zone("VT Testville"))
    }

    // Channels.

    @Test
    fun `channel rules rename repeater and simplex channels after the template`() {
        val out = named("(?i)parrot => Prt\n^Mount (.*) => $1 Mt")
        out.channels.map { it.name } shouldContainExactly listOf("Local Prt", "Vermont", "Valley Mt", "Local Prt", "Calling Prt 146.52")
    }

    @Test
    fun `without rules simplex channels keep their names`() {
        named("").channels.last().name shouldBe "Calling Parrot 146.52"
        entries.filter { it.code.startsWith("RENAME") } shouldBe emptyList()
    }

    @Test
    fun `a mode and a zone pattern each limit a channel rule`() {
        val zonedIr = zoned()
        val fm = named("FM :: (?i)parrot => Prt", zonedIr)
        fm.channels.map { it.name } shouldContainExactly listOf("Local Parrot", "Vermont", "Mount Valley", "Local Parrot", "Calling Prt 146.52")

        val vt = named("DMR ^VT :: Local => Lcl", zonedIr)
        nameOf(vt, ir.channels[0].id) shouldBe "Lcl Parrot"
        nameOf(vt, ir.channels[3].id) shouldBe "Local Parrot" // in NH

        // A channel in no zone never matches a zone pattern, but does match a rule without one.
        val unzoned = zonedIr.copy(zones = emptyList())
        named("^VT :: Local => Lcl\nVermont => Vt", unzoned).channels.map { it.name }.take(2) shouldContainExactly listOf("Local Parrot", "Vt")
    }

    @Test
    fun `the zone pattern sees the zone names the Zones rules gave`() {
        val renamedZones = zoned("^VT (.*) => Vermont $1")
        nameOf(named("^Vermont :: Local => Lcl", renamedZones), ir.channels[0].id) shouldBe "Lcl Parrot"
        nameOf(named("^VT :: Local => Lcl", renamedZones), ir.channels[0].id) shouldBe "Local Parrot"
    }

    @Test
    fun `renamed channels are shortened to the radio after the rules`() {
        val short = DeviceProfile("short", "Made Up 8", DeviceLimits(channelNameLength = 8))
        val out = named("Calling => Call", profile = short)
        out.channels.last().name.length shouldBe 8
        entries.single { it.code == "NAME_SHORTENED" && it.subject == "Call Parrot 146.52" }.detail shouldContain "8 characters"
    }

    @Test
    fun `channel rules are reported once each`() {
        named("Parrot => Prt\nNowhere => Here\n^Vermont$ =>")
        entries.filter { it.code.startsWith("RENAME") }.map { "${it.severity} ${it.code} ${it.subject}: ${it.detail}" } shouldContainExactly listOf(
            "WARN RENAME_EMPTY Vermont: the rules leave this channel's name empty, so it keeps it",
            "INFO RENAME_RULE line 1: Parrot => Prt: matched 3 channels",
            "WARN RENAME_UNUSED line 2: Nowhere => Here: matched no channel",
            "INFO RENAME_RULE line 3: ^Vermont$ =>: matched 1 channel",
        )
        entries.filter { it.code.startsWith("RENAME") }.map { it.stage }.toSet() shouldBe setOf("transform:transform-names")
        entries.none { it.severity == Severity.ERROR } shouldBe true
    }

    @Test
    fun `the rules fields are blocks of lines`() {
        listOf(zones.descriptor.parameters, names.descriptor.parameters).forEach { specs ->
            val type = specs.single { it.key == "rules" }.type as io.brulejr.pluginapi.parameter.ParameterType.Text
            type.lines shouldBe RenameRules.LINES
            type.maxLength shouldBe RenameRules.MAX_LENGTH
        }
        shouldThrow<IllegalArgumentException> { io.brulejr.pluginapi.parameter.ParameterType.Text(lines = 0) }
    }

    private fun digital(repeater: CandidateRepeater, tg: Int) = DigitalChannel(
        StableIds.digitalChannel(repeater.poolId, tg, Timeslot.TS2), "${repeater.name} $tg", repeater.rxHz, repeater.txHz, Power.HIGH,
        colorCode = repeater.colorCode!!, timeslot = Timeslot.TS2, txTalkgroupId = "tg-$tg", provenance = Provenance(repeater.id),
    )
}
