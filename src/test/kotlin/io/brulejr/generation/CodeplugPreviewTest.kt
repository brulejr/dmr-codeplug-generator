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

import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Step 4e: the page's row budget and report limits for the codeplug preview (ADR-0032). */
class CodeplugPreviewTest {

    private fun channel(id: String) = PreviewChannel(id = id, name = "Channel $id", mode = "FM", rxHz = 146_520_000, txHz = 146_520_000, power = "high")

    private fun preview(entries: List<ReportEntry> = emptyList()) = CodeplugPreview(
        view = PreviewView.COMMON,
        counts = emptyMap(),
        channels = (1..7).map { channel("c$it") },
        zones = listOf(Zone("z1", "First", listOf("c1", "c2")), Zone("z2", "Second", listOf("c3", "c4", "c5")), Zone("z3", "Third", listOf("c6"))),
        scanLists = emptyList(),
        rxGroupLists = emptyList(),
        talkgroups = emptyList(),
        entries = entries,
    )

    @Test
    fun `zones past the row budget show counts only`() {
        val zones = preview().zonesWithin(budget = 4)

        zones.map { it.name } shouldContainExactly listOf("First", "Second", "Third", null)
        zones.map { it.channelCount } shouldContainExactly listOf(2, 3, 1, 1)
        zones[0].channels!!.map { it.id } shouldContainExactly listOf("c1", "c2")
        // Second would pass the budget, so it and every zone after it have their counts only.
        zones.drop(1).map { it.channels } shouldContainExactly listOf(null, null, null)
    }

    @Test
    fun `within the budget every zone lists its channels, and channels in no zone come last`() {
        val zones = preview().zonesWithin(budget = 7)

        zones.map { it.channels?.map(PreviewChannel::id) } shouldContainExactly
            listOf(listOf("c1", "c2"), listOf("c3", "c4", "c5"), listOf("c6"), listOf("c7"))
        preview().unzoned() shouldContainExactly listOf("c7")
    }

    @Test
    fun `the report lists the first entries of each code and counts the rest`() {
        val entries = (1..SHOWN_PER_CODE + 3).map { ReportEntry(Severity.INFO, ReportStage.EXPAND, "MANY", "s$it", null) } +
            ReportEntry(Severity.WARN, ReportStage.SELECT, "ONE", "one", null)
        val preview = preview(entries)

        preview.shownEntries().size shouldBe SHOWN_PER_CODE + 1
        preview.hiddenCounts() shouldBe mapOf("MANY" to 3)
    }
}
