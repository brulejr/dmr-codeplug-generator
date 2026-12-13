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
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetContext
import io.brulejr.plugins.target.qdmr.QdmrTargetPlugin
import io.brulejr.plugins.target.qdmr.QdmrTargetDatafill
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * Step 4a's exit criterion: the same made-up recipe, written for qdmr's generic profile and
 * for the DM-32UV, gives two outputs, each with its report, matching the golden files byte
 * for byte. On a mismatch the actual output is left in `build/golden-actual/fit/`.
 */
class FitGoldenTest {

    private val settings = RadioSettings("N0CALL", 1234567, introLines = listOf("N0CALL"))
    private val talkgroups = (1..40).map { CandidateTalkgroup("BrandMeister", 3100 + it, "Made Up Talkgroup $it") }

    /** One DMR repeater with 40 talkgroups on both timeslots (80 channels), an FM repeater and a simplex channel. */
    private val candidates = CandidateSet(
        repeaters = listOf(
            CandidateRepeater(
                poolId = 1, callsign = "N0CALL", name = "Sampleton Hilltop", rxHz = 442_112_500, txHz = 447_112_500,
                mode = RepeaterMode.DMR, colorCode = 1, city = "Sampleton", region = "US-VT", country = "US", network = "BrandMeister",
                talkgroupPlan = talkgroups.flatMap { tg -> listOf(TalkgroupPlanEntry(tg.id, Timeslot.TS1), TalkgroupPlanEntry(tg.id, Timeslot.TS2)) },
            ),
            CandidateRepeater(
                poolId = 2, callsign = "N1CALL", name = "Testville Valley", rxHz = 146_940_000, txHz = 146_340_000,
                mode = RepeaterMode.FM, rxTone = Tone.Ctcss(1000), txTone = Tone.Ctcss(1000), city = "Testville", region = "US-VT", country = "US",
            ),
        ),
        simplex = listOf(CandidateSimplex(poolId = 3, name = "National Calling", freqHz = 146_520_000, mode = SimplexMode.FM)),
        talkgroups = talkgroups,
    )

    @Test
    fun `the generic profile takes the codeplug as it is`() = golden(QdmrTargetPlugin.GENERIC, "generic")

    @Test
    fun `the DM-32UV gets split zones, cut lists and shorter names`() = golden(QdmrTargetPlugin.DM32UV, "dm32uv")

    @Test
    fun `the GD-168 keeps larger zones and RX group lists but shortens names`() = golden(QdmrTargetPlugin.D168UV, "d168uv")

    private fun golden(profile: DeviceProfile, name: String) {
        val expansion = Expander("Made Up Recipe", settings).expand(candidates)
        val fitted = DeviceFitter(profile).fit(expansion.ir)
        val entries = (expansion.report + fitted.report).toMutableList()
        val yaml = ByteArrayOutputStream()
        val context = object : TargetContext {
            override val params = ParameterValues()
            override val deviceProfile = profile
            override val report = ReportSink { entries += it }
        }
        QdmrTargetPlugin(QdmrTargetDatafill()).write(fitted.ir, emptySequence(), { if (it == "codeplug.yaml") yaml else ByteArrayOutputStream() }, context)
        // Both files are compared before either fails, so both actual outputs are left behind.
        val results = listOf(compare("$name.yaml", yaml.toString(Charsets.UTF_8)), compare("$name-report.txt", entries.joinToString("") { line(it) }))
        results.forEach { (actual, expected) -> actual shouldBe expected }
    }

    private fun line(entry: ReportEntry) = "${entry.severity} ${entry.stage} ${entry.code} ${entry.subject}: ${entry.detail.orEmpty()}\n"

    private fun compare(file: String, actual: String): Pair<String, String?> {
        val expected = javaClass.getResource("/golden/fit/$file")?.readText()
        if (actual != expected) {
            val dir = Path.of("build", "golden-actual", "fit").also(Files::createDirectories)
            Files.writeString(dir.resolve(file), actual)
        }
        return actual to expected
    }
}
