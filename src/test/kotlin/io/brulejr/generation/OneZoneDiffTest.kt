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
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetContext
import io.brulejr.pluginapi.transform.TransformContext
import io.brulejr.plugins.target.qdmr.QdmrTargetDatafill
import io.brulejr.plugins.target.qdmr.QdmrTargetPlugin
import io.brulejr.plugins.transform.core.NamesTransformPlugin
import io.brulejr.plugins.transform.core.OrderTransformPlugin
import io.brulejr.plugins.transform.core.ScanListsTransformPlugin
import io.brulejr.plugins.transform.core.ZonesTransformPlugin
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

/**
 * Step 4d: with the default chain (Zones, Names, Scan lists, Order), a change to one repeater changes one zone
 * of the codeplug and nothing else; a new repeater in a new town adds one zone.
 */
class OneZoneDiffTest {

    private val settings = RadioSettings("N0CALL", 1234567)
    private val talkgroups = listOf(9, 91, 3133, 3150, 3181).map { CandidateTalkgroup("BrandMeister", it, "Made Up $it") }
    private val chain = listOf(ZonesTransformPlugin(), NamesTransformPlugin(), ScanListsTransformPlugin(), OrderTransformPlugin())

    private fun repeater(id: Long, city: String, region: String, rxHz: Long, vararg tgs: Int) = CandidateRepeater(
        poolId = id, callsign = "N${id}CALL", name = "$city Hill", rxHz = rxHz, txHz = rxHz + 5_000_000, mode = RepeaterMode.DMR,
        colorCode = 1, city = city, region = region, country = "US", network = "BrandMeister",
        talkgroupPlan = tgs.map { TalkgroupPlanEntry(talkgroups.first { t -> t.number == it }.id, if (it == 91) Timeslot.TS1 else Timeslot.TS2) },
    )

    private val base = listOf(
        repeater(1, "Sampleton", "US-VT", 442_112_500, 9, 91, 3150),
        repeater(2, "Madeup Falls", "US-NH", 443_450_000, 9, 3133),
        repeater(3, "Testville", "US-VT", 444_100_000, 9, 91, 3150, 3181),
        repeater(4, "Sampleton", "US-VT", 447_900_000, 9, 3150),
    )
    private val simplex = listOf(CandidateSimplex(5, "Calling", 146_520_000, SimplexMode.FM))

    private fun build(repeaters: List<CandidateRepeater>): CodeplugIR {
        val candidates = CandidateSet(repeaters, simplex, talkgroups)
        val context = object : TransformContext {
            override val deviceProfile = DeviceProfile("generic", "Any radio")
            override val report = ReportSink { }
            override fun candidate(id: String) = candidates.candidate(id)
        }
        val expanded = Expander("Made Up Recipe", settings).expand(candidates).ir
        return chain.fold(expanded) { ir, plugin -> plugin.apply(ir, ParameterValues(), context) }
    }

    /** Each zone as its name and the names and frequencies of its channels, in order. */
    private fun zones(ir: CodeplugIR): List<Pair<String, List<String>>> {
        val byId = ir.channels.associateBy { it.id }
        return ir.zones.map { zone -> zone.name to zone.channelIds.map { id -> byId.getValue(id).let { "${it.name}@${it.rxHz}" } } }
    }

    private fun yaml(ir: CodeplugIR): String {
        val out = ByteArrayOutputStream()
        val context = object : TargetContext {
            override val params = ParameterValues()
            override val deviceProfile = DeviceProfile("generic", "Any radio")
            override val report = ReportSink { }
        }
        QdmrTargetPlugin(QdmrTargetDatafill()).write(ir, emptySequence(), { out }, context)
        return out.toString(Charsets.UTF_8)
    }

    @Test
    fun `the same data gives the same codeplug`() {
        yaml(build(base)) shouldBe yaml(build(base.reversed()))
    }

    @Test
    fun `a talkgroup added to one repeater changes only its zone`() {
        val before = zones(build(base))
        val changed = base.map { if (it.poolId == 3L) repeater(3, "Testville", "US-VT", 444_100_000, 9, 91, 3133, 3150, 3181) else it }
        val after = zones(build(changed))
        after.map { it.first } shouldContainExactly before.map { it.first }
        val differing = before.zip(after).filter { (b, a) -> b != a }
        differing shouldHaveSize 1
        differing.single().first.first shouldBe "VT Testville"
    }

    @Test
    fun `a repeater in a new town adds one zone and leaves the others alone`() {
        val before = zones(build(base))
        val after = zones(build(base + repeater(6, "Newtown", "US-NH", 441_000_000, 9)))
        after.filter { it !in before }.map { it.first } shouldContainExactly listOf("NH Newtown")
        after.filter { it in before } shouldContainExactly before
    }
}
