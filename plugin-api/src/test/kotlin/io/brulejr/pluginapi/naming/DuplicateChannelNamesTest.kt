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
package io.brulejr.pluginapi.naming

import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.ChannelNameScope
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Repeated channel names reported, never renamed (ADR-0052, decision 8). */
class DuplicateChannelNamesTest {

    private val names = listOf("Parrot", "parrot", "Local", "Local", "Other")
    private val ir = CodeplugIR(
        settings = RadioSettings("N0CALL", 1234567),
        channels = names.indices.map { AnalogChannel("c$it", "ignored", 146_520_000, 146_520_000, Power.LOW, Bandwidth.WIDE) },
        zones = listOf(
            Zone("z-1", "One", listOf("c0", "c2", "c4")),
            Zone("z-2", "Two", listOf("c1", "c3", "c4")),
        ),
    )

    private fun run(scope: ChannelNameScope): List<ReportEntry> {
        val entries = mutableListOf<ReportEntry>()
        DuplicateChannelNames.report(ir, names, scope, "made-up reason", ReportSink { entries += it }) shouldBe entries.size
        return entries
    }

    @Test
    fun `across the codeplug each repeated name is one error, ignoring case`() {
        val entries = run(ChannelNameScope.CODEPLUG)
        entries.map { it.subject } shouldContainExactlyInAnyOrder listOf("Parrot", "Local")
        entries.forEach {
            it.severity shouldBe Severity.ERROR
            it.stage shouldBe ReportStage.WRITE
            it.code shouldBe DuplicateChannelNames.CODE
        }
        entries.first { it.subject == "Parrot" }.detail shouldBe
            "2 channels named \"Parrot\": made-up reason. Turn on the zone suffix in the Channels transform, or rename them on this radio's Edits tab"
    }

    @Test
    fun `within zones a name repeated across zones is fine, and a channel in two zones counts once in each`() {
        run(ChannelNameScope.ZONE).shouldBeEmpty()

        val crowded = ir.copy(zones = listOf(Zone("z-1", "One", listOf("c0", "c1", "c4", "c4"))))
        val entries = mutableListOf<ReportEntry>()
        DuplicateChannelNames.report(crowded, names, ChannelNameScope.ZONE, "why", ReportSink { entries += it })
        entries.map { it.detail!!.substringBefore(":") } shouldContainExactly listOf("2 channels named \"Parrot\" in zone \"One\"")
    }

    @Test
    fun `formats that link channels by id report nothing`() {
        run(ChannelNameScope.ANY).shouldBeEmpty()
    }
}
