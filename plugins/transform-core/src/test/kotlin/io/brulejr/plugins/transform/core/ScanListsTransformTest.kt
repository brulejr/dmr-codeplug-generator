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
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.transform.TransformContext
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/** The Scan lists transform's groupings, filters and rules (ADR-0050), on made-up repeaters. */
class ScanListsTransformTest {

    private val zones = ZonesTransformPlugin()
    private val scanLists = ScanListsTransformPlugin()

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

    private val entries = mutableListOf<ReportEntry>()
    private val context = object : TransformContext {
        override val deviceProfile = DeviceProfile("generic", "Any radio")
        override val report = ReportSink { entries += it }
        override fun candidate(id: String) = candidates[id]
    }

    /** The made-up channels in zones by site: VT Sampleton, NH Madeup Falls, Nowhere Peak and Simplex. */
    private val zoned: CodeplugIR = run {
        val channels = listOf<Channel>(
            digital(repeaters[0], 9, Timeslot.TS2), digital(repeaters[0], 3150, Timeslot.TS2),
            analog(StableIds.analogChannel(2), "Sampleton Valley", repeaters[1].rxHz, repeaters[1].txHz, repeaters[1].id),
            digital(repeaters[2], 9, Timeslot.TS2),
            digital(repeaters[3], 9, Timeslot.TS1),
            analog(StableIds.simplexChannel(5), simplex[0].name, simplex[0].freqHz, simplex[0].freqHz, simplex[0].id),
            DigitalChannel(StableIds.simplexChannel(6), simplex[1].name, simplex[1].freqHz, simplex[1].freqHz, Power.LOW,
                colorCode = 1, timeslot = Timeslot.TS1, txTalkgroupId = "tg-99", provenance = Provenance(simplex[1].id)),
        )
        val ir = CodeplugIR(
            settings = RadioSettings("N0CALL", 1234567),
            channels = channels,
            zones = listOf(Zone(StableIds.zone("Made Up Recipe"), "Made Up Recipe", channels.map { it.id })),
            talkgroups = listOf(TalkgroupContact("tg-9", "Local", 9), TalkgroupContact("tg-3150", "Vermont", 3150), TalkgroupContact("tg-99", "Simplex", 99)),
        )
        zones.apply(ir, ParameterValues(), context).also { entries.clear() }
    }

    private fun apply(vararg params: Pair<String, Any>): CodeplugIR = scanLists.apply(zoned, ParameterValues(mapOf(*params)), context)

    private fun lists(out: CodeplugIR) = out.scanLists.associate { it.name to it.channelIds }

    @ParameterizedTest
    @ValueSource(strings = ["perZone", "network", "band", "one"])
    fun `scan lists match the golden file for each grouping`(mode: String) {
        val out = apply(ScanListsTransformPlugin.MODE to mode)
        val actual = out.scanLists.joinToString("") { list -> "${list.id} | ${list.name}: ${list.channelIds.joinToString(", ")}\n" } +
            out.channels.joinToString("") { "${it.id} scans ${it.scanListId}\n" }
        val expected = javaClass.getResource("/golden/scan-lists/$mode.txt")?.readText()
        if (actual != expected) {
            val dir = Path.of("build", "golden-actual", "scan-lists").also(Files::createDirectories)
            Files.writeString(dir.resolve("$mode.txt"), actual)
        }
        actual shouldBe expected
    }

    @Test
    fun `without the new parameters each zone still gets its list and nothing is reported`() {
        val out = scanLists.apply(zoned, ParameterValues(), context)
        lists(out) shouldBe zoned.zones.associate { it.name to it.channelIds }
        out.scanLists.map { it.id } shouldBe zoned.zones.map { StableIds.scanList(it.name) }
        entries.shouldBeEmpty()
    }

    @Test
    fun `network and band lists are named as the Zones transform names its zones, simplex in Simplex`() {
        for (by in listOf("network", "band")) {
            val zonesBy = zones.apply(zoned, ParameterValues(mapOf(ZonesTransformPlugin.BY to by)), context)
            lists(apply(ScanListsTransformPlugin.MODE to by)) shouldBe zonesBy.zones.associate { it.name to it.channelIds }
        }
        lists(apply(ScanListsTransformPlugin.MODE to "one")) shouldBe mapOf("All" to zoned.channels.map { it.id })
    }

    @Test
    fun `the mode filter scans only DMR or only FM channels`() {
        val dmr = apply(ScanListsTransformPlugin.MODE to "one", ScanListsTransformPlugin.MODES to "dmr")
        lists(dmr) shouldBe mapOf("All" to listOf("ch-1-9-ts2", "ch-1-3150-ts2", "ch-3-9-ts2", "ch-4-9-ts1", "sx-6"))
        dmr.channels.filterIsInstance<AnalogChannel>().mapNotNull { it.scanListId }.shouldBeEmpty()
        val fm = apply(ScanListsTransformPlugin.MODE to "one", ScanListsTransformPlugin.MODES to "fm")
        lists(fm) shouldBe mapOf("All" to listOf("ch-2-fm", "sx-5"))
    }

    @Test
    fun `channel name patterns pick and leave out channels, and the filters combine`() {
        lists(apply(ScanListsTransformPlugin.INCLUDE to "Sampleton")) shouldBe mapOf("VT Sampleton" to listOf("ch-1-9-ts2", "ch-1-3150-ts2", "ch-2-fm"))
        lists(apply(ScanListsTransformPlugin.EXCLUDE to "(?i)simplex|3150")) shouldBe mapOf(
            "VT Sampleton" to listOf("ch-1-9-ts2", "ch-2-fm"),
            "NH Madeup Falls" to listOf("ch-3-9-ts2"),
            "Nowhere Peak" to listOf("ch-4-9-ts1"),
            "Simplex" to listOf("sx-5"),
        )
        val both = apply(
            ScanListsTransformPlugin.MODE to "one",
            ScanListsTransformPlugin.MODES to "dmr",
            ScanListsTransformPlugin.INCLUDE to " 9$",
            ScanListsTransformPlugin.EXCLUDE to "Nowhere",
        )
        lists(both) shouldBe mapOf("All" to listOf("ch-1-9-ts2", "ch-3-9-ts2"))
        both.channels.filter { it.scanListId != null }.map { it.id } shouldBe listOf("ch-1-9-ts2", "ch-3-9-ts2")
    }

    @Test
    fun `the zone filter picks which zones get a list, and which channels other groupings scan`() {
        lists(apply(ScanListsTransformPlugin.ZONES to "^(VT|NH) ")) shouldBe mapOf(
            "VT Sampleton" to listOf("ch-1-9-ts2", "ch-1-3150-ts2", "ch-2-fm"),
            "NH Madeup Falls" to listOf("ch-3-9-ts2"),
        )
        lists(apply(ScanListsTransformPlugin.MODE to "band", ScanListsTransformPlugin.ZONES to "^VT")) shouldBe mapOf(
            "UHF" to listOf("ch-1-9-ts2", "ch-1-3150-ts2"),
            "VHF" to listOf("ch-2-fm"),
        )
    }

    @Test
    fun `a channel in a matching zone and another is only in the matching zone's list`() {
        val twice = zoned.copy(zones = zoned.zones + Zone("zone-favourites", "Favourites", listOf("ch-3-9-ts2")))
        val out = scanLists.apply(twice, ParameterValues(mapOf(ScanListsTransformPlugin.ZONES to "^Fav")), context)
        lists(out) shouldBe mapOf("Favourites" to listOf("ch-3-9-ts2"))
        out.channels.single { it.id == "ch-3-9-ts2" }.scanListId shouldBe StableIds.scanList("Favourites")
    }

    @Test
    fun `the filters report what they left out, and warn when nothing is scanned`() {
        apply(ScanListsTransformPlugin.MODES to "fm")
        entries.map { it.code to it.subject } shouldContainExactly listOf("SCAN_LIST_FILTERED" to "5 channels")
        entries.single().severity shouldBe Severity.INFO
        entries.clear()

        val none = apply(ScanListsTransformPlugin.INCLUDE to "nothing has this")
        none.scanLists.shouldBeEmpty()
        none.channels.mapNotNull { it.scanListId }.shouldBeEmpty()
        entries.map { it.code } shouldContainExactly listOf("SCAN_LIST_FILTERED", "SCAN_LIST_NONE")
        entries.last().severity shouldBe Severity.WARN
    }

    @Test
    fun `rules rename lists, which keep their ids, and lists renamed alike stay apart`() {
        val out = apply(ScanListsTransformPlugin.RULES to "^(VT|NH) (.*) => \$2\n# a comment\nNowhere Peak => Madeup Falls\nunused => x")
        out.scanLists.map { it.name } shouldBe listOf("Sampleton", "Madeup Falls", "Madeup Falls", "Simplex")
        out.scanLists.map { it.id } shouldBe zoned.zones.map { StableIds.scanList(it.name) }
        out.channels.single { it.id == "ch-4-9-ts1" }.scanListId shouldBe StableIds.scanList("Nowhere Peak")
        entries.map { it.code to it.detail } shouldContainExactly listOf(
            "RENAME_RULE" to "matched 2 scan lists",
            "RENAME_RULE" to "matched 1 scan list",
            "RENAME_UNUSED" to "matched no scan list",
            "RENAME_SCAN_LIST_CLASH" to "2 scan lists have this name; they stay separate lists",
        )
    }

    @Test
    fun `bad patterns and rules are found when saving, by field`() {
        scanLists.check(ParameterValues(mapOf(ScanListsTransformPlugin.INCLUDE to "Sampleton", ScanListsTransformPlugin.RULES to "a => b"))).shouldBeEmpty()
        val problems = scanLists.check(
            ParameterValues(
                mapOf(
                    ScanListsTransformPlugin.ZONES to "(VT",
                    ScanListsTransformPlugin.INCLUDE to "[",
                    ScanListsTransformPlugin.EXCLUDE to "ok",
                    ScanListsTransformPlugin.RULES to "fine => yes\nVT :: a => b",
                ),
            ),
        )
        problems.keys shouldBe setOf(ScanListsTransformPlugin.ZONES, ScanListsTransformPlugin.INCLUDE, ScanListsTransformPlugin.RULES)
        problems.getValue(ScanListsTransformPlugin.ZONES) shouldStartWith "is not a valid pattern: "
        problems.getValue(ScanListsTransformPlugin.RULES) shouldBe "line 2: only channel rules take limits before ::"
    }

    @Test
    fun `the descriptor offers the groupings, filters and a rules field`() {
        scanLists.descriptor.version shouldBe "1.1.0"
        scanLists.descriptor.parameters.map { it.key } shouldBe listOf("mode", "modes", "zones", "include", "exclude", "rules")
    }

    private fun digital(repeater: CandidateRepeater, tg: Int, timeslot: Timeslot) = DigitalChannel(
        StableIds.digitalChannel(repeater.poolId, tg, timeslot), "${repeater.name} $tg", repeater.rxHz, repeater.txHz, Power.HIGH,
        colorCode = repeater.colorCode!!, timeslot = timeslot, txTalkgroupId = "tg-$tg", provenance = Provenance(repeater.id),
    )

    private fun analog(id: String, name: String, rx: Long, tx: Long, candidateId: String) =
        AnalogChannel(id, name, rx, tx, Power.HIGH, Bandwidth.WIDE, provenance = Provenance(candidateId))
}
