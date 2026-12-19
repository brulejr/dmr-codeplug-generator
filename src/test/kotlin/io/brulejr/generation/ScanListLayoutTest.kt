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
import io.brulejr.recipe.LayoutScanList
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Step 15b: a layer's scan list layout, its changes and its replay (ADR-0050, decisions 7 to 10). */
class ScanListLayoutTest {
    private val editor = CodeplugEditor("edit:common")

    // Made-up channels: the FM list scans Ridge and Valley; Parrot and Peak are in no list.
    private val ir = CodeplugIR(
        settings = RadioSettings(callsign = "N0CALL", dmrId = 1234567),
        talkgroups = listOf(TalkgroupContact("tg-9990", "Parrot", 9990)),
        channels = listOf(
            DigitalChannel("ch-1-9990-ts1", "Parrot", 442_000_000, 447_000_000, Power.HIGH, colorCode = 1, timeslot = Timeslot.TS1, txTalkgroupId = "tg-9990"),
            AnalogChannel("ch-2-fm", "Ridge", 146_640_000, 146_040_000, Power.HIGH, Bandwidth.WIDE, scanListId = "scan-fm"),
            AnalogChannel("ch-3-fm", "Valley", 146_700_000, 146_100_000, Power.HIGH, Bandwidth.WIDE, scanListId = "scan-fm"),
            AnalogChannel("ch-4-fm", "Peak", 147_300_000, 147_900_000, Power.HIGH, Bandwidth.WIDE),
        ),
        zones = listOf(Zone("zone-vt", "VT Sampleton", listOf("ch-1-9990-ts1", "ch-2-fm", "ch-3-fm", "ch-4-fm"))),
        scanLists = listOf(ScanList("scan-fm", "FM", listOf("ch-2-fm", "ch-3-fm"))),
    )

    private fun layout(vararg lists: LayoutScanList, unscanned: List<String> = emptyList()) =
        CodeplugEdits().withScanLayout(lists.toList(), unscanned)

    private fun scanned(out: CodeplugIR) = out.channels.associate { it.name to out.scanLists.firstOrNull { l -> l.id == it.scanListId }?.name }

    @Test
    fun `without a layout the lists are the transforms' with the channels' scan list edits`() {
        val edits = CodeplugEdits().withFields("ch-4-fm", mapOf("scanList" to "Hills"))
        val start = editor.scanLayout(ir, edits)
        start.lists.map { it.name to it.channelIds } shouldContainExactly listOf("FM" to listOf("ch-2-fm", "ch-3-fm"), "Hills" to listOf("ch-4-fm"))
        start.unscanned shouldContainExactly listOf("ch-1-9990-ts1")
    }

    @Test
    fun `a layout gives the codeplug its lists in order, renamed, each channel scanning its first`() {
        val edits = layout(
            LayoutScanList("scan-mine", "Mine", listOf("ch-4-fm", "ch-1-9990-ts1")),
            LayoutScanList("scan-fm", "Analog", listOf("ch-3-fm", "ch-2-fm", "ch-4-fm")),
        )
        val (out, report) = editor.apply(ir, edits)
        out.scanLists.map { it.name to it.channelIds } shouldContainExactly listOf(
            "Mine" to listOf("ch-4-fm", "ch-1-9990-ts1"),
            "Analog" to listOf("ch-3-fm", "ch-2-fm", "ch-4-fm"),
        )
        scanned(out) shouldBe mapOf("Parrot" to "Mine", "Ridge" to "Analog", "Valley" to "Analog", "Peak" to "Mine")
        report.map { it.code } shouldContain "EDIT_SCAN_LISTS"
    }

    @Test
    fun `starting a layout takes over the channels' scan list edits, keeping their other fields`() {
        val edits = CodeplugEdits().withFields("ch-4-fm", mapOf("scanList" to "Hills", "name" to "Peak Top"))
            .withScanLayout(listOf(LayoutScanList("scan-hills", "Hills", listOf("ch-4-fm"))), listOf("ch-1-9990-ts1", "ch-2-fm", "ch-3-fm"))
        edits.channels shouldBe mapOf("ch-4-fm" to mapOf("name" to "Peak Top"))
        val (out, _) = editor.apply(ir, edits)
        scanned(out) shouldBe mapOf("Parrot" to null, "Ridge" to null, "Valley" to null, "Peak Top" to "Hills")
    }

    @Test
    fun `a channel new to the layout joins its own list if laid out, or none, with a warning`() {
        // Ridge and Valley are placed nowhere: Ridge's list is laid out, Peak's own list (none) is not.
        val edits = layout(LayoutScanList("scan-fm", "FM", listOf("ch-3-fm")), unscanned = listOf("ch-1-9990-ts1"))
        val (out, report) = editor.apply(ir, edits)
        out.scanLists.single().channelIds shouldContainExactly listOf("ch-3-fm", "ch-2-fm")
        scanned(out)["Peak"] shouldBe null
        report.filter { it.code == "EDIT_NEW_CHANNEL" }.map { it.subject to it.detail } shouldContainExactly listOf(
            "Ridge" to "not in the edited scan lists; put in scan list \"FM\"",
            "Peak" to "not in the edited scan lists; scanned in no list",
        )
    }

    @Test
    fun `an emptied list stays in the layout but is left out of the codeplug, and a hidden channel keeps its place`() {
        val lists = listOf(LayoutScanList("scan-fm", "FM", listOf("ch-2-fm", "ch-3-fm")), LayoutScanList("scan-empty", "Empty", emptyList()))
        val edits = CodeplugEdits().withScanLayout(lists, listOf("ch-1-9990-ts1", "ch-4-fm")).withHidden("ch-2-fm", true)
        val (out, report) = editor.apply(ir, edits)
        out.scanLists.map { it.name to it.channelIds } shouldContainExactly listOf("FM" to listOf("ch-3-fm"))
        report.filter { it.code == "EDIT_EMPTIED" }.map { it.subject } shouldContainExactly listOf("Empty")
        report.none { it.code == "EDIT_NEW_CHANNEL" } shouldBe true
        editor.scanLayout(ir, edits).lists.first().channelIds shouldContainExactly listOf("ch-2-fm", "ch-3-fm")
    }

    @Test
    fun `the editor's changes move channels between lists, to none and to a new list`() {
        val start = editor.scanLayout(ir, CodeplugEdits())
        val moved = start.channelMoved("ch-2-fm", "scan-fm", "Hills")
        moved.lists.map { it.name to it.channelIds } shouldContainExactly listOf("FM" to listOf("ch-3-fm"), "Hills" to listOf("ch-2-fm"))
        moved.channelMoved("ch-1-9990-ts1", null, "fm").lists.first().channelIds shouldContainExactly listOf("ch-3-fm", "ch-1-9990-ts1")
        val none = moved.channelMoved("ch-3-fm", "scan-fm", "")
        none.unscanned shouldContain "ch-3-fm"
        none.lists.first().channelIds shouldBe emptyList()

        val removed = start.withList("Hills").withoutList("scan-fm")
        removed.lists.map { it.name } shouldContainExactly listOf("Hills")
        removed.unscanned shouldContainExactly listOf("ch-1-9990-ts1", "ch-4-fm", "ch-2-fm", "ch-3-fm")
        start.withList("Hills").listMoved("scan-hills", -1).lists.map { it.name } shouldContainExactly listOf("Hills", "FM")
        start.channelMovedWithin("scan-fm", "ch-3-fm", -1).lists.single().channelIds shouldContainExactly listOf("ch-3-fm", "ch-2-fm")
        start.renamed("scan-fm", " Analog ").lists.single().name shouldBe "Analog"

        shouldThrow<CodeplugEditException> { start.channelMoved("ch-2-fm", "scan-gone", "FM") }
        shouldThrow<CodeplugEditException> { start.channelMovedWithin("scan-fm", "ch-4-fm", 1) }
    }

    @Test
    fun `a layout's names must differ, be given and fit`() {
        checkScanLayout(listOf(LayoutScanList("a", "One", emptyList()), LayoutScanList("b", "Two", listOf("ch-2-fm"))), emptyList()).shouldBeEmpty()
        checkScanLayout(listOf(LayoutScanList("a", "One", emptyList()), LayoutScanList("b", "one", emptyList())), emptyList()) shouldBe
            mapOf("scanLists.name" to "must differ from list to list: One")
        checkScanLayout(listOf(LayoutScanList("a", "x".repeat(33), emptyList())), emptyList()) shouldBe mapOf("scanLists.name" to "is at most 32 characters")
        checkScanLayout(listOf(LayoutScanList("a", "One", emptyList()), LayoutScanList("a", "Two", emptyList())), emptyList()) shouldBe
            mapOf("scanLists.id" to "must differ from list to list")
    }
}
