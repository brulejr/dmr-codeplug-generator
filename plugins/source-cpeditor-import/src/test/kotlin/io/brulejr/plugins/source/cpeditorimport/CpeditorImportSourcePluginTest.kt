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

package io.brulejr.plugins.source.cpeditorimport

import io.brulejr.pluginapi.codeplug.ChannelGrouping
import io.brulejr.pluginapi.codeplug.ZonePlace
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourceHttp
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment
import io.brulejr.pluginapi.source.SourceUpload
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.InputStream
import java.time.Instant
import org.junit.jupiter.api.Test

/** Step 1d: CPEditor's JSON codeplug and CSV export, both made up, into the pool's records (ADR-0021). */
class CpeditorImportSourcePluginTest {

    private val plugin = CpeditorImportSourcePlugin(CpeditorImportDatafill())
    private val warnings = mutableListOf<Pair<String, Int?>>()

    private fun resource(name: String): ByteArray = javaClass.getResourceAsStream("/$name")!!.use { it.readAllBytes() }

    private fun fetch(bytes: ByteArray, vararg params: Pair<String, Any>): SourceBatch {
        val ctx = object : SourceContext {
            override val params = ParameterValues(mapOf(*params))
            override val upload = object : SourceUpload {
                override val filename = "codeplug"
                override val contentType: String? = null
                override fun open(): InputStream = bytes.inputStream()
            }
            override val lastSuccessfulRun: Instant? = null
            override val http = SourceHttp { _, _ -> error("no network in an import") }
            override fun warn(message: String, line: Int?) {
                warnings += message to line
            }
        }
        return plugin.fetch(ctx)
    }

    private fun json(vararg params: Pair<String, Any>) = fetch(resource("made-up-codeplug.json"), *params)

    private fun csv(vararg params: Pair<String, Any>) = fetch(resource("made-up-codeplug.csv"), *params)

    @Test
    fun `the JSON codeplug and the CSV export of one codeplug give the same records`() {
        json() shouldBe csv()
        json(CpeditorImportSourcePlugin.SKIP_ZONES to "Testing") shouldBe csv(CpeditorImportSourcePlugin.SKIP_ZONES to "Testing")
    }

    @Test
    fun `channels on one frequency pair are one repeater, its talkgroup channels its plan`() {
        val batch = json(CpeditorImportSourcePlugin.SKIP_ZONES to "Testing")

        batch.repeaters.map { it.name } shouldContainExactly
            listOf("Sampleton UHF", "Sampleton UHF DMR", "Testville VHF DMR", "Exampleton VHF DMR", "Sample DCS")
        val dmr = batch.repeaters.single { it.nativeKey == "448575000-443575000@VT/Sampleton" }
        dmr.mode shouldBe RepeaterMode.DMR
        dmr.colorCode shouldBe 5
        dmr.callsign shouldBe "N0CALL"
        Triple(dmr.city, dmr.region, dmr.country) shouldBe Triple("Sampleton", "VT", "US")
        dmr.network shouldBe "BrandMeister"
        batch.assignments.filter { it.repeaterNativeKey == dmr.nativeKey } shouldContainExactly listOf(
            SourceTalkgroupAssignment(dmr.nativeKey, "BrandMeister", 9, Timeslot.TS2),
            SourceTalkgroupAssignment(dmr.nativeKey, "BrandMeister", 3150, Timeslot.TS2),
            SourceTalkgroupAssignment(dmr.nativeKey, "BrandMeister", 8, Timeslot.TS1),
            SourceTalkgroupAssignment(dmr.nativeKey, "BrandMeister", 91, Timeslot.TS1),
        )
        batch.talkgroups.associate { it.number to it.name } shouldBe mapOf(9 to "Local", 3150 to "Vermont", 8 to "Regional", 91 to "Worldwide")
        warnings.map { it.first } shouldContainExactly listOf(
            "left out 1 channels in zones Testing",
            "1 channels call a private contact rather than a talkgroup; they add nothing to a talkgroup plan",
        )
    }

    @Test
    fun `an FM repeater keeps its channel name and tones, and has no network`() {
        val batch = json()
        val fm = batch.repeaters.single { it.name == "Sampleton UHF" }
        fm.mode shouldBe RepeaterMode.FM
        fm.colorCode.shouldBeNull()
        fm.network.shouldBeNull()
        fm.txTone shouldBe Tone.Ctcss(1109)
        fm.rxTone shouldBe Tone.Ctcss(1148)
        batch.repeaters.single { it.name == "Sample DCS" }.txTone shouldBe Tone.Dcs(343)
    }

    @Test
    fun `without skipping the test zone, the most common color code wins with a warning`() {
        val batch = json()
        batch.repeaters.single { it.nativeKey == "448575000-443575000@VT/Sampleton" }.colorCode shouldBe 5
        warnings.map { it.first }.single { "disagree" in it } shouldBe
            "448.575 MHz in Sampleton, VT: channels disagree on the color code (5 in VT Sampleton; 7 in Testing); using 5"
    }

    @Test
    fun `one frequency pair in zones of two places is two repeaters`() {
        val vhf = json().repeaters.filter { it.rxHz == 145_460_000L }
        vhf.map { Triple(it.nativeKey, it.city, it.colorCode) } shouldContainExactly listOf(
            Triple("145460000-144860000@NH/Testville", "Testville", 1),
            Triple("145460000-144860000@MA/Exampleton", "Exampleton", 2),
        )
        warnings.none { "145.46" in it.first } shouldBe true
    }

    @Test
    fun `equal frequencies are simplex channels`() {
        val simplex = json().simplex
        simplex.map { Triple(it.name, it.freqHz, it.mode) } shouldContainExactlyInAnyOrder listOf(
            Triple("Calling", 146_520_000L, SimplexMode.FM),
            Triple("DMR Simplex", 441_000_000L, SimplexMode.DMR),
        )
        simplex.single { it.mode == SimplexMode.DMR }.colorCode shouldBe 1
    }

    @Test
    fun `the network is a parameter`() {
        val batch = json(CpeditorImportSourcePlugin.NETWORK to "TGIF")
        batch.talkgroups.map { it.network }.toSet() shouldBe setOf("TGIF")
        batch.assignments.map { it.network }.toSet() shouldBe setOf("TGIF")
    }

    @Test
    fun `a bad channel is skipped with a warning on its line`() {
        val csv = String(resource("made-up-codeplug.csv")).replace("146520000,146520000", "abc,146520000")
        val batch = fetch(csv.toByteArray())
        batch.simplex.map { it.name } shouldContainExactly listOf("DMR Simplex")
        warnings.single { "skipped" in it.first } shouldBe ("Emergency / Calling skipped: Rx Frequency 'abc' is not a frequency in Hz" to 12)
    }

    @Test
    fun `files that are not CPEditor's are refused`() {
        shouldThrow<IllegalArgumentException> { fetch("""{"Zones": "none"}""".toByteArray()) }.message shouldContain "no Zones list"
        shouldThrow<IllegalArgumentException> { fetch("{ not json".toByteArray()) }.message shouldContain "not valid JSON"
        shouldThrow<IllegalArgumentException> { fetch("kind,name\nrepeater,X\n".toByteArray()) }.message shouldContain
            "no Zone, Channel Name, Rx Frequency, Tx Frequency, Type column"
        shouldThrow<IllegalArgumentException> { fetch(byteArrayOf(0xC3.toByte(), 0x28)) }.message shouldBe "the file is not UTF-8 text"
        shouldThrow<IllegalArgumentException> { json(CpeditorImportSourcePlugin.SKIP_ZONES to "VT Sampleton, NH Testville, MA Exampleton, Testing, Emergency") }
            .message shouldBe "the file has no channels to import"
    }

    @Test
    fun `names, bands, callsigns and talkgroup names`() {
        ChannelGrouping.band(146_940_000) shouldBe "VHF"
        ChannelGrouping.band(442_100_000) shouldBe "UHF"
        ChannelGrouping.band(29_620_000) shouldBe "29.62 MHz"
        ChannelGrouping.callsignIn("N1CALL Hill") shouldBe "N1CALL"
        ChannelGrouping.callsignIn("VT St Wide").shouldBeNull()
        ChannelGrouping.callsignIn("TG3100").shouldBeNull()
        ChannelGrouping.talkgroupName("9 Local", 9) shouldBe "Local"
        ChannelGrouping.talkgroupName("9 Local", 10) shouldBe "9 Local"
        ZonePlace.of("ON Sampleton") shouldBe ZonePlace("Sampleton", "ON", "CA")
        ZonePlace.of("Emergency").shouldBeNull()
        ZonePlace.of("ZZ Nowhere").shouldBeNull()
    }

    @Test
    fun `the descriptor takes the file, the network and the zones to skip`() {
        plugin.descriptor.parameters.map { it.key } shouldHaveSize 3
        plugin.descriptor.parameters.single { it.key == "network" }.default shouldBe "BrandMeister"
    }
}
