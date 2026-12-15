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

import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.ir.ScanList
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.recipe.CodeplugEdits
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Step 10a: replaying a layer's channel edits and hidden channels (ADR-0045). */
class CodeplugEditorTest {
    private val editor = CodeplugEditor("edit:common")

    // Made-up channels: two sites' zones, both scanned by the FM list.
    private val ir = CodeplugIR(
        settings = RadioSettings(callsign = "N0CALL", dmrId = 1234567),
        talkgroups = listOf(TalkgroupContact("tg-9990", "Parrot", 9990)),
        channels = listOf(
            DigitalChannel("ch-1-9990-ts1", "Parrot", 442_000_000, 447_000_000, Power.HIGH, colorCode = 1, timeslot = Timeslot.TS1, txTalkgroupId = "tg-9990"),
            AnalogChannel("ch-2-fm", "Ridge", 146_640_000, 146_040_000, Power.HIGH, Bandwidth.WIDE, scanListId = "scan-fm"),
            AnalogChannel("ch-3-fm", "Valley", 146_700_000, 146_100_000, Power.HIGH, Bandwidth.WIDE, scanListId = "scan-fm"),
        ),
        zones = listOf(Zone("zone-vt", "VT Sampleton", listOf("ch-1-9990-ts1", "ch-2-fm")), Zone("zone-nh", "NH Testville", listOf("ch-3-fm"))),
        scanLists = listOf(ScanList("scan-fm", "FM", listOf("ch-2-fm", "ch-3-fm"))),
    )

    @Test
    fun `no edits change nothing and report nothing`() {
        editor.apply(ir, CodeplugEdits()) shouldBe (ir to emptyList())
    }

    @Test
    fun `fields are set and reported, and bandwidth on a DMR channel is left alone`() {
        val edits = CodeplugEdits()
            .withFields("ch-1-9990-ts1", mapOf("name" to "Parrot Hill", "power" to "low", "bandwidth" to "narrow"))
            .withFields("ch-2-fm", mapOf("bandwidth" to "narrow", "power" to "max"))
        val (edited, report) = editor.apply(ir, edits)

        val dmr = edited.channels[0] as DigitalChannel
        (dmr.name to dmr.power) shouldBe ("Parrot Hill" to Power.LOW)
        val fm = edited.channels[1] as AnalogChannel
        (fm.bandwidth to fm.power) shouldBe (Bandwidth.NARROW to Power.MAX)
        report.map { it.code to it.subject } shouldContainExactlyInAnyOrder
            listOf("EDIT_CHANNEL" to "Parrot", "EDIT_IGNORED" to "Parrot", "EDIT_CHANNEL" to "Ridge")
        report.all { it.stage == "edit:common" } shouldBe true
    }

    @Test
    fun `a scan list edit moves the channel, adds a list by a new name, and drops a list it empties`() {
        val edits = CodeplugEdits()
            .withFields("ch-1-9990-ts1", mapOf("scanList" to "fm")) // an existing list, by name in any case
            .withFields("ch-2-fm", mapOf("scanList" to "Hills"))
            .withFields("ch-3-fm", mapOf("scanList" to null))
        val (edited, report) = editor.apply(ir, edits)

        edited.scanLists.map { it.name to it.channelIds } shouldContainExactly
            listOf("FM" to listOf("ch-1-9990-ts1"), "Hills" to listOf("ch-2-fm"))
        edited.channels.map { it.scanListId } shouldContainExactly listOf("scan-fm", "scan-hills", null)
        report.map { it.code } shouldContainExactlyInAnyOrder listOf("EDIT_CHANNEL", "EDIT_CHANNEL", "EDIT_CHANNEL")
    }

    @Test
    fun `hidden channels leave the channels, zones and scan lists, and what they empty goes too`() {
        val (edited, report) = editor.apply(ir, CodeplugEdits().withHidden("ch-3-fm", true).withHidden("ch-2-fm", true))

        edited.channels.map { it.id } shouldContainExactly listOf("ch-1-9990-ts1")
        edited.zones.map { it.name to it.channelIds } shouldContainExactly listOf("VT Sampleton" to listOf("ch-1-9990-ts1"))
        edited.scanLists.shouldBeEmpty()
        report.map { it.code to it.subject } shouldContainExactlyInAnyOrder listOf(
            "EDIT_HIDDEN" to "Ridge", "EDIT_HIDDEN" to "Valley", "EDIT_EMPTIED" to "NH Testville", "EDIT_EMPTIED" to "FM",
        )
    }

    @Test
    fun `an edit whose channel is gone is reported as unused, and the rest still apply`() {
        val edits = CodeplugEdits().withFields("ch-99-fm", mapOf("name" to "Gone")).withHidden("sx-7", true)
            .withFields("ch-2-fm", mapOf("name" to "Ridge Top"))
        val (edited, report) = editor.apply(ir, edits)

        edited.channels[1].name shouldBe "Ridge Top"
        report.filter { it.code == "EDIT_UNUSED" }.map { it.subject } shouldContainExactly listOf("ch-99-fm", "sx-7")
    }

    @Test
    fun `field values are checked and kept in their stored form`() {
        checkChannelField("power", " HIGH ").getOrNull() shouldBe "high"
        checkChannelField("name", "  Parrot   Hill ").getOrNull() shouldBe "Parrot Hill"
        checkChannelField("scanList", null).isSuccess shouldBe true
        checkChannelField("name", null).exceptionOrNull()?.message shouldBe "cannot be cleared"
        checkChannelField("power", "turbo").exceptionOrNull()?.message shouldBe "is one of min, low, mid, high, max"
        checkChannelField("name", "x".repeat(33)).exceptionOrNull()?.message shouldBe "is at most 32 characters"
        checkChannelField("rxHz", "446000000").exceptionOrNull()?.message shouldBe "is not a channel field an edit can set"
    }
}
