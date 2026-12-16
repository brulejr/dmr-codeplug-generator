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
import io.brulejr.pluginapi.target.DeviceFeature
import io.brulejr.pluginapi.target.DeviceLimits
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.recipe.AddedChannel
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.recipe.LayoutZone
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

/** Step 10e: a radio's layer of edits between two fits, and the radio's limits on it (ADR-0045). */
class RadioLayerTest {
    private val layer = "target-made-up/small"

    // A made-up radio: three channels, two a zone, names of 8 characters, FM only.
    private val profile = DeviceProfile(
        id = "small",
        name = "Small",
        limits = DeviceLimits(maxChannels = 3, maxChannelsPerZone = 2, channelNameLength = 8, zoneNameLength = 8, scanListNameLength = 6),
        features = setOf(DeviceFeature.ANALOG),
    )

    private fun fm(n: Int) = AnalogChannel("ch-$n-fm", "FM $n", 146_000_000L + n * 15_000, 146_000_000L + n * 15_000, Power.HIGH, Bandwidth.WIDE)

    private fun ir(count: Int) = CodeplugIR(
        settings = RadioSettings(callsign = "N0CALL", dmrId = 1234567),
        channels = (1..count).map(::fm),
        zones = listOf(Zone("zone-a", "A", (1..count).map { "ch-$it-fm" })),
        scanLists = listOf(ScanList("scan-fm", "FM", (1..count).map { "ch-$it-fm" })),
    )

    private val added = AddedChannel("hand-r1", "zone-a", mapOf("kind" to "fm", "name" to "Simplex", "rxMhz" to "146.52", "txMhz" to "146.52", "power" to "low", "bandwidth" to "wide"))

    @Test
    fun `without edits the codeplug is fitted once, as before`() {
        val fitted = CodeplugBuilder.fit(ir(2), profile, layer, CodeplugEdits())
        fitted.ir shouldBe DeviceFitter(profile).fit(ir(2)).ir
        fitted.input shouldBe fitted.ir
        fitted.entries.shouldBeEmpty()
    }

    @Test
    fun `a radio's edits apply after the fit, by the fitted ids, and fitting again changes nothing within its limits`() {
        // Three channels in a zone of two: the fit splits zone-a into zone-a-1 and zone-a-2.
        val edits = CodeplugEdits()
            .withFields("ch-1-fm", mapOf("name" to "Calling"))
            .withLayout(listOf(LayoutZone("zone-a-1", "Main", listOf("ch-2-fm", "ch-1-fm")), LayoutZone("zone-a-2", "A 2", listOf("ch-3-fm"))))
        val fitted = CodeplugBuilder.fit(ir(3), profile, layer, edits)

        fitted.input.zones.map { it.id } shouldContainExactly listOf("zone-a-1", "zone-a-2")
        fitted.ir.channels.first { it.id == "ch-1-fm" }.name shouldBe "Calling"
        fitted.ir.zones.map { it.name to it.channelIds } shouldContainExactly listOf("Main" to listOf("ch-2-fm", "ch-1-fm"), "A 2" to listOf("ch-3-fm"))
        val stages = fitted.entries.map { it.stage }
        stages shouldContain "fit"
        stages shouldContain "edit:$layer"
        // The second fit had nothing to do: every fit entry is the first fit's, before the edits.
        fitted.entries.dropWhile { it.stage == "fit" }.map { it.stage }.toSet() shouldBe setOf("edit:$layer")
    }

    @Test
    fun `a pool grown past the radio after its edits is fitted again, with the fit's report`() {
        // Saved when the pool had two channels: one added by hand makes three, all the radio holds.
        val edits = CodeplugEdits().withAdded(added)
        CodeplugBuilder.fit(ir(2), profile, layer, edits).ir.channels.map { it.id } shouldContainExactly listOf("ch-1-fm", "ch-2-fm", "hand-r1")

        // The pool grew to three: the fit holds them, the added channel makes four, and the second fit cuts it.
        val grown = CodeplugBuilder.fit(ir(3), profile, layer, edits)
        grown.edited.channels.size shouldBe 4
        grown.ir.channels.size shouldBe 3
        val second = grown.entries.dropWhile { it.stage == "fit" }.dropWhile { it.stage != "fit" }
        second.map { it.code } shouldContain "FIT_CHANNELS"
    }

    @Test
    fun `the limit check names each new breach and leaves alone those that were there`() {
        val check = RadioLimitCheck(profile)
        val base = DeviceFitter(profile).fit(ir(2)).ir
        check.breaches(base).shouldBeEmpty()

        val editor = CodeplugEditor("edit:$layer")
        fun after(edits: CodeplugEdits) = editor.apply(base, edits).first

        val longName = check.added(base, after(CodeplugEdits().withFields("ch-1-fm", mapOf("name" to "Calling channel"))))
        longName["name"]!! shouldContain "8 characters"
        val longList = check.added(base, after(CodeplugEdits().withFields("ch-1-fm", mapOf("scanList" to "Hilltops"))))
        longList["scanList"]!! shouldContain "6 characters"
        val fullZone = check.added(base, after(CodeplugEdits().withAdded(added)))
        fullZone shouldContainKey "zone"
        fullZone["zone"]!! shouldContain "2 channels a zone of Small"
        val dmr = AddedChannel("hand-r2", null, mapOf("kind" to "dmr", "name" to "Parrot", "rxMhz" to "442", "txMhz" to "447", "power" to "high", "colorCode" to "1", "timeslot" to "1", "network" to "BrandMeister", "talkgroup" to "9990"))
        check.added(base, after(CodeplugEdits().withAdded(dmr)))["kind"]!! shouldContain "no DMR channels"

        // A breach already there is not this change's: renaming another channel is fine.
        val before = after(CodeplugEdits().withFields("ch-1-fm", mapOf("name" to "Calling channel")))
        check.added(before, after(CodeplugEdits().withFields("ch-1-fm", mapOf("name" to "Calling channel")).withFields("ch-2-fm", mapOf("name" to "Ridge")))).shouldBeEmpty()
    }

    @Test
    fun `a radio layer's added channels get ids apart from the common layer's`() {
        CodeplugEdits().nextAddedId() shouldBe "hand-1"
        CodeplugEdits().nextAddedId(layer) shouldBe "hand-r1"
        CodeplugEdits().withAdded(added).nextAddedId(layer) shouldBe "hand-r2"
        CodeplugEdits().withAdded(added).nextAddedId() shouldBe "hand-1"
    }

    @Test
    fun `digital channels on timeslot 2 break a radio with timeslot 1 only`() {
        val dmrRadio = profile.copy(features = setOf(DeviceFeature.DMR), limits = DeviceLimits.NONE)
        val ts2 = DigitalChannel("ch-9-9990-ts2", "Parrot", 442_000_000, 447_000_000, Power.HIGH, colorCode = 1, timeslot = Timeslot.TS2, txTalkgroupId = "tg-9990")
        val with = CodeplugIR(settings = RadioSettings(callsign = "N0CALL", dmrId = 1234567), talkgroups = listOf(TalkgroupContact("tg-9990", "Parrot", 9990)), channels = listOf(ts2))
        RadioLimitCheck(dmrRadio).breaches(with).map { it.field } shouldContainExactly listOf("timeslot")
    }
}
