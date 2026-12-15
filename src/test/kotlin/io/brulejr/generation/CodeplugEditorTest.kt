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
import io.brulejr.recipe.AddedChannel
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.recipe.LayoutZone
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Steps 10a and 10d: replaying a layer's channel edits, hidden channels and added channels (ADR-0045). */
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

    @Test
    fun `added channels join their zone, or New when it is gone, and a DMR one brings its talkgroup`() {
        val edits = CodeplugEdits()
            .withAdded(AddedChannel("hand-1", "zone-nh", mapOf("kind" to "fm", "name" to "Calling", "rxMhz" to "146.52", "txMhz" to "146.52", "power" to "low", "txTone" to "C1000", "scanList" to "FM")))
            .withAdded(
                AddedChannel(
                    "hand-2", "zone-gone",
                    mapOf("kind" to "dmr", "name" to "Hill TS2", "rxMhz" to "442.1125", "txMhz" to "447.1125", "power" to "high", "colorCode" to "3",
                        "timeslot" to "2", "network" to "BrandMeister", "talkgroup" to "3100", "talkgroupName" to "USA"),
                ),
            )
            .withAdded(AddedChannel("hand-3", null, mapOf("kind" to "fm", "name" to "Loose", "rxMhz" to "146.55", "power" to "high")))
        val (edited, report) = editor.apply(ir, edits)

        edited.zones.map { it.name to it.channelIds } shouldContainExactly listOf(
            "VT Sampleton" to listOf("ch-1-9990-ts1", "ch-2-fm"),
            "NH Testville" to listOf("ch-3-fm", "hand-1"),
            "New" to listOf("hand-2"),
        )
        val fm = edited.channels.single { it.id == "hand-1" } as AnalogChannel
        listOf(fm.rxHz, fm.txHz, fm.power, fm.txTone?.text, fm.scanListId) shouldContainExactly listOf(146_520_000L, 146_520_000L, Power.LOW, "C1000", "scan-fm")
        val dmr = edited.channels.single { it.id == "hand-2" } as DigitalChannel
        listOf(dmr.colorCode, dmr.timeslot, dmr.txTalkgroupId) shouldContainExactly listOf(3, Timeslot.TS2, "tg-brandmeister-3100")
        edited.talkgroups.map { it.name to it.number } shouldContain ("USA" to 3100)
        edited.channels.single { it.id == "hand-3" }.let { it.txHz shouldBe it.rxHz }
        report.map { it.code to it.subject } shouldContainExactlyInAnyOrder listOf(
            "EDIT_ADDED" to "Calling", "EDIT_ADDED" to "Hill TS2", "EDIT_ADDED" to "Loose", "EDIT_NEW_CHANNEL" to "Hill TS2",
        )
    }

    @Test
    fun `with a zone layout, the layout places an added channel, and edits apply to it after it is added`() {
        val edits = CodeplugEdits()
            .withAdded(AddedChannel("hand-1", "zone-nh", mapOf("kind" to "fm", "name" to "Calling", "rxMhz" to "146.52", "power" to "high")))
            .withLayout(listOf(LayoutZone("zone-mine", "Mine", listOf("hand-1", "ch-3-fm"))), listOf("ch-1-9990-ts1", "ch-2-fm"))
            .withHidden("ch-2-fm", true)
        val (edited, report) = editor.apply(ir, edits)

        edited.zones.map { it.name to it.channelIds } shouldContainExactly listOf("Mine" to listOf("hand-1", "ch-3-fm"))
        edited.channels.map { it.id } shouldContainExactly listOf("hand-1", "ch-3-fm", "ch-1-9990-ts1")
        report.map { it.code } shouldNotContain "EDIT_NEW_CHANNEL"
    }

    @Test
    fun `an added channel's fields are checked as the pool checks them, with defaults filled in`() {
        checkAddedChannel(mapOf("kind" to "FM", "name" to "  Calling   2m ", "rxMhz" to "146.520", "rxTone" to "D023", "txTone" to "")).getOrThrow() shouldBe
            mapOf("kind" to "fm", "name" to "Calling 2m", "rxMhz" to "146.52", "txMhz" to "146.52", "power" to "high", "bandwidth" to "wide", "rxTone" to "D023N")
        val refused = (checkAddedChannel(mapOf("kind" to "dmr", "name" to "X", "rxMhz" to "442.1", "bandwidth" to "narrow")).exceptionOrNull() as CodeplugEditException).errors
        refused shouldBe mapOf(
            "bandwidth" to "is not a field of DMR channels",
            "colorCode" to "is required",
            "timeslot" to "is required",
            "network" to "is required",
            "talkgroup" to "is required",
        )
    }
}
