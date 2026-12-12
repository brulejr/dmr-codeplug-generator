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

import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.time.Instant

/** Step 4a: report pages show the first 200 entries of each code; report.json keeps every one. */
class GenerationReportTest {

    private fun entry(code: String, n: Int) = ReportEntry(Severity.WARN, ReportStage.FIT, code, "Made up $n", "detail $n")

    private val report = GenerationReport(
        runId = 1, recipe = "Made up", target = "target-qdmr", deviceProfile = "dm32uv",
        startedAt = Instant.EPOCH, finishedAt = Instant.EPOCH, files = listOf("codeplug.yaml"), counts = mapOf("channels" to 4000),
        entries = (1..250).map { entry("FIT_CHANNELS", it) } + (1..3).map { entry("FIT_ZONES", it) },
    )

    @Test
    fun `pages show the first 200 of each code and count the rest`() {
        report.shownEntries().size shouldBe 203
        report.shownEntries().last().subject shouldBe "Made up 3"
        report.hiddenCounts() shouldBe mapOf("FIT_CHANNELS" to 50)
        report.shownEntries(2).map { it.subject } shouldContainExactly listOf("Made up 1", "Made up 2", "Made up 1", "Made up 2")
    }

    @Test
    fun `the HTML report says how many it leaves out`() {
        val html = ReportHtml.render(report)
        html shouldContain "Made up 200<"
        html shouldNotContain "Made up 201<"
        html shouldContain "FIT_CHANNELS has 50 more"
    }
}
