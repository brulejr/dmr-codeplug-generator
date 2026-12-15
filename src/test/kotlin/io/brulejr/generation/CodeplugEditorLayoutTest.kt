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
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.report.Severity
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.recipe.LayoutZone
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Step 10c: an edited zone layout, replayed over a codeplug that changes, and undone in parts (ADR-0045). */
class CodeplugEditorLayoutTest {
    private val editor = CodeplugEditor("edit:common")

    private fun fm(id: Int, name: String) =
        AnalogChannel("ch-$id-fm", name, 146_000_000L + id * 60_000, 146_000_000L + id * 60_000, Power.HIGH, Bandwidth.WIDE)

    // Made-up channels: two sites' zones and a simplex channel in no zone.
    private val ir = CodeplugIR(
        settings = RadioSettings(callsign = "N0CALL", dmrId = 1234567),
        channels = listOf(fm(1, "Ridge"), fm(2, "Valley"), fm(3, "Hill"), fm(4, "Simplex")),
        zones = listOf(Zone("zone-vt", "VT Sampleton", listOf("ch-1-fm", "ch-2-fm")), Zone("zone-nh", "NH Testville", listOf("ch-3-fm"))),
    )

    private val layout = CodeplugEdits().withLayout(
        listOf(
            LayoutZone("zone-nh", "Hills", listOf("ch-3-fm", "ch-1-fm")),
            LayoutZone("zone-local", "Local", listOf("ch-2-fm")),
            LayoutZone("zone-spare", "Spare", emptyList()),
        ),
        unzoned = listOf("ch-4-fm"),
    )

    @Test
    fun `an edited layout gives the zones, their order and the channels' order`() {
        val (edited, report) = editor.apply(ir, layout)

        edited.zones.map { it.name to it.channelIds } shouldContainExactly listOf(
            "Hills" to listOf("ch-3-fm", "ch-1-fm"), "Local" to listOf("ch-2-fm"), "Spare" to emptyList(),
        )
        edited.channels.map { it.id } shouldContainExactly listOf("ch-3-fm", "ch-1-fm", "ch-2-fm", "ch-4-fm")
        report.map { it.code } shouldContainExactly listOf("EDIT_ZONES")
    }

    @Test
    fun `a channel new to the pool joins the laid-out zone with its transformed zone's id, or New, with a warning`() {
        val grown = ir.copy(
            channels = ir.channels + fm(5, "Notch") + fm(6, "Brook"),
            zones = listOf(Zone("zone-vt", "VT Sampleton", listOf("ch-1-fm", "ch-2-fm", "ch-6-fm")), Zone("zone-nh", "NH Testville", listOf("ch-3-fm", "ch-5-fm"))),
        )
        val (edited, report) = editor.apply(grown, layout)

        edited.zones.map { it.name to it.channelIds } shouldContainExactly listOf(
            "Hills" to listOf("ch-3-fm", "ch-1-fm", "ch-5-fm"), "Local" to listOf("ch-2-fm"), "Spare" to emptyList(), "New" to listOf("ch-6-fm"),
        )
        report.filter { it.code == "EDIT_NEW_CHANNEL" }.map { it.severity to it.subject } shouldContainExactly
            listOf(Severity.WARN to "Notch", Severity.WARN to "Brook")
    }

    @Test
    fun `a channel gone from the pool leaves the layout silently, and a hidden one keeps its place for later`() {
        val shrunk = ir.copy(channels = ir.channels.filterNot { it.id == "ch-1-fm" }, zones = listOf(Zone("zone-vt", "VT Sampleton", listOf("ch-2-fm")), ir.zones[1]))
        val (edited, report) = editor.apply(shrunk, layout.withHidden("ch-3-fm", true))

        edited.zones.map { it.channelIds } shouldContainExactly listOf(emptyList(), listOf("ch-2-fm"), emptyList())
        report.map { it.code } shouldContainExactly listOf("EDIT_HIDDEN", "EDIT_ZONES")
        CodeplugEditor.layout(shrunk, layout.withHidden("ch-3-fm", true)).zones[0].channelIds shouldContainExactly listOf("ch-3-fm")
    }

    @Test
    fun `undoing the layout brings back the transforms' zones`() {
        val undone = layout.withHidden("ch-4-fm", true).withLayout(null)
        undone.unzoned.shouldBeEmpty()
        val (edited, _) = editor.apply(ir, undone)

        edited.zones shouldBe ir.zones
        CodeplugEditor.layout(ir, CodeplugEdits()).unzoned shouldContainExactly listOf("ch-4-fm")
    }

    @Test
    fun `the editor's layout changes rename, add, remove and move zones and channels`() {
        var l = CodeplugEditor.layout(ir, CodeplugEdits())
        l = l.renamed("zone-nh", " Hills ").withZone("Hills 2").withZone("Hills 2")
        l.zones.map { it.id to it.name } shouldContainExactly listOf(
            "zone-vt" to "VT Sampleton", "zone-nh" to "Hills", "zone-hills-2" to "Hills 2", "zone-hills-2-2" to "Hills 2",
        )
        l = l.withoutZone("zone-hills-2-2").zoneMoved("zone-hills-2", -5)
        l.zones.map { it.id } shouldContainExactly listOf("zone-hills-2", "zone-vt", "zone-nh")

        l = l.channelMoved("ch-4-fm", null, "zone-hills-2").channelMoved("ch-1-fm", "zone-vt", "zone-hills-2")
            .channelMovedWithin("zone-hills-2", "ch-1-fm", -1)
        l.zones[0].channelIds shouldContainExactly listOf("ch-1-fm", "ch-4-fm")
        l.unzoned.shouldBeEmpty()
        l = l.withoutZone("zone-hills-2")
        l.unzoned shouldContainExactly listOf("ch-1-fm", "ch-4-fm")
        l.channelMoved("ch-2-fm", "zone-vt", null).unzoned shouldContainExactly listOf("ch-1-fm", "ch-4-fm", "ch-2-fm")

        shouldThrow<CodeplugEditException> { l.renamed("zone-gone", "X") }.errors shouldContainKey "zone"
        shouldThrow<CodeplugEditException> { l.channelMoved("ch-3-fm", "zone-vt", null) }.errors shouldContainKey "channel"
    }

    @Test
    fun `parts of a layout go back to the transforms' zones`() {
        val original = CodeplugEditor.layout(ir, CodeplugEdits())
        val edited = original.renamed("zone-nh", "Hills").channelMoved("ch-1-fm", "zone-vt", "zone-nh").channelMoved("ch-4-fm", null, "zone-nh")
        edited.zones[1].channelIds shouldContainExactly listOf("ch-3-fm", "ch-1-fm", "ch-4-fm")

        edited.nameUndone("zone-nh", original).zones[1].name shouldBe "NH Testville"
        // Hill's channels as the transforms made them: Ridge back to VT, Simplex to no zone.
        val undone = edited.channelsUndone("zone-nh", original)
        undone.zones.map { it.channelIds } shouldContainExactly listOf(listOf("ch-2-fm", "ch-1-fm"), listOf("ch-3-fm"))
        undone.unzoned shouldContainExactly listOf("ch-4-fm")
        // A channel taken back from where it went.
        original.channelMoved("ch-3-fm", "zone-nh", "zone-vt").channelsUndone("zone-nh", original).zones.map { it.channelIds } shouldContainExactly
            listOf(listOf("ch-1-fm", "ch-2-fm"), listOf("ch-3-fm"))

        val back = edited.zoneUndone("ch-1-fm", original).zoneUndone("ch-4-fm", original)
        back.zones.map { it.channelIds } shouldContainExactly listOf(listOf("ch-2-fm", "ch-1-fm"), listOf("ch-3-fm"))
        back.unzoned shouldContainExactly listOf("ch-4-fm")

        shouldThrow<CodeplugEditException> { edited.withZone("Spare").nameUndone("zone-spare", original) }
        shouldThrow<CodeplugEditException> { edited.withoutZone("zone-vt").zoneUndone("ch-2-fm", original) }.errors shouldContainKey "zone"
        CodeplugEdits().withFields("ch-1-fm", mapOf("name" to "X")).withHidden("ch-2-fm", true).withLayout(layout.zones)
            .withoutChannelEdits() shouldBe CodeplugEdits().withLayout(layout.zones)
    }

    @Test
    fun `a layout is checked for names and ids`() {
        checkLayout(layout.zones!!, emptyList()) shouldBe emptyMap()
        // A large pool's transforms make a zone per site, hundreds of them.
        checkLayout((1..400).map { LayoutZone("zone-$it", "Site $it", emptyList()) }, emptyList()) shouldBe emptyMap()
        checkLayout(listOf(LayoutZone("a", "Hills", emptyList()), LayoutZone("b", "HILLS", emptyList())), emptyList()) shouldBe
            mapOf("zones.name" to "must differ from zone to zone: Hills")
        checkLayout(listOf(LayoutZone("a", "", emptyList())), emptyList()) shouldBe mapOf("zones.name" to "is required")
        checkLayout(listOf(LayoutZone("a", "x".repeat(33), emptyList())), emptyList()) shouldBe mapOf("zones.name" to "is at most 32 characters")
        checkLayout(listOf(LayoutZone("a", "A", emptyList()), LayoutZone("a", "B", emptyList())), emptyList()) shouldBe
            mapOf("zones.id" to "must differ from zone to zone")
    }
}
