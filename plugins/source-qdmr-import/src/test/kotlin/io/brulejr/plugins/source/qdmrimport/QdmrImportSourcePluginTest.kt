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

package io.brulejr.plugins.source.qdmrimport

import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.CallType
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourceHttp
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment
import io.brulejr.pluginapi.source.SourceUpload
import io.brulejr.plugins.target.qdmr.QdmrYamlWriter
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.time.Instant

/** Made-up qdmr codeplugs (ADR-0041): one shaped like a dmrconf read, and what `target-qdmr` writes. */
class QdmrImportSourcePluginTest {
    private val plugin = QdmrImportSourcePlugin(QdmrImportDatafill())

    private class Context(private val text: String, params: Map<String, Any> = emptyMap()) : SourceContext {
        val warnings = mutableListOf<String>()
        override val params = ParameterValues(params)
        override val upload = object : SourceUpload {
            override val filename = "codeplug.yaml"
            override val contentType: String? = null
            override fun open() = ByteArrayInputStream(text.toByteArray())
        }
        override val lastSuccessfulRun: Instant? = null
        override val http = SourceHttp { _, _ -> error("an import does not fetch") }
        override fun warn(message: String, line: Int?) {
            warnings += message
        }
    }

    private fun import(text: String, params: Map<String, Any> = emptyMap()): Pair<SourceBatch, List<String>> {
        val ctx = Context(text, params)
        return plugin.fetch(ctx) to ctx.warnings
    }

    private val madeUp = javaClass.getResource("/made-up-codeplug.yaml")!!.readText()

    @Test
    fun `a dmrconf-shaped codeplug imports to repeaters, simplex channels and plans, tags and all`() {
        val (batch, warnings) = import(madeUp, mapOf(QdmrImportSourcePlugin.SKIP_ZONES to "testing"))

        val dmr = batch.repeaters.single { it.mode == RepeaterMode.DMR }
        dmr.nativeKey shouldBe "442000000-447000000@VT/Sampleton"
        dmr.name shouldBe "Sampleton UHF DMR"
        dmr.colorCode shouldBe 3
        dmr.city shouldBe "Sampleton"
        dmr.region shouldBe "VT"
        dmr.callsign shouldBe "N1CALL"
        dmr.network shouldBe "BrandMeister"
        batch.assignments shouldContainExactly listOf(
            SourceTalkgroupAssignment(dmr.nativeKey, "BrandMeister", 9, Timeslot.TS2),
            SourceTalkgroupAssignment(dmr.nativeKey, "BrandMeister", 91, Timeslot.TS1),
        )
        batch.talkgroups shouldContainExactlyInAnyOrder listOf(
            SourceTalkgroup("BrandMeister", 9, "Local"),
            SourceTalkgroup("BrandMeister", 91, "Worldwide"),
        )

        val fm = batch.repeaters.filter { it.mode == RepeaterMode.FM }.associateBy { it.name }
        fm.keys shouldBe setOf("Hill FM", "Odd DCS")
        fm.getValue("Hill FM").txHz shouldBe 146_340_000L
        fm.getValue("Hill FM").txTone shouldBe Tone.Ctcss(1000)
        fm.getValue("Odd DCS").rxTone shouldBe Tone.Dcs(23, inverted = true)
        fm.getValue("Odd DCS").txTone shouldBe Tone.Dcs(23)
        batch.simplex.map { it.freqHz to it.mode } shouldContainExactlyInAnyOrder listOf(
            146_520_000L to SimplexMode.FM,
            441_000_000L to SimplexMode.DMR,
        )

        warnings.single { it.startsWith("Broken contact") } shouldContain "cont99"
        warnings.single { it.startsWith("Bad frequency") } shouldContain "not a frequency"
        warnings.single { it.startsWith("left out") } shouldContain "Testing"
        warnings.single { it.contains("private contact") } shouldContain "1 channels"
    }

    @Test
    fun `what target-qdmr writes reads back to the same repeaters and talkgroups`() {
        val ir = CodeplugIR(
            settings = RadioSettings(callsign = "N0CALL", dmrId = 1234567),
            talkgroups = listOf(
                TalkgroupContact("tg-local", "Local", 9),
                TalkgroupContact("tg-ww", "Worldwide", 91),
                TalkgroupContact("tg-parrot", "Parrot", 9990, CallType.PRIVATE),
            ),
            channels = listOf(
                DigitalChannel("r1-9", "Local", 442_000_000, 447_000_000, Power.HIGH, colorCode = 7, timeslot = Timeslot.TS2, txTalkgroupId = "tg-local"),
                DigitalChannel("r1-91", "WW", 442_000_000, 447_000_000, Power.HIGH, colorCode = 7, timeslot = Timeslot.TS1, txTalkgroupId = "tg-ww"),
                AnalogChannel(
                    "r2", "Hill FM", 146_940_000, 146_340_000, Power.HIGH, Bandwidth.WIDE,
                    rxTone = Tone.Ctcss(1000), txTone = Tone.Ctcss(1000),
                ),
                AnalogChannel("s1", "2m Calling", 146_520_000, 146_520_000, Power.HIGH, Bandwidth.WIDE),
            ),
            zones = listOf(Zone("z1", "NH Elsewhere", listOf("r1-9", "r1-91")), Zone("z2", "FM", listOf("r2", "s1"))),
        )

        val (batch, _) = import(QdmrYamlWriter().write(ir))

        batch.repeaters.map { Triple(it.rxHz, it.txHz, it.mode) } shouldContainExactlyInAnyOrder listOf(
            Triple(442_000_000L, 447_000_000L, RepeaterMode.DMR),
            Triple(146_940_000L, 146_340_000L, RepeaterMode.FM),
        )
        val dmr = batch.repeaters.single { it.mode == RepeaterMode.DMR }
        dmr.colorCode shouldBe 7
        dmr.region shouldBe "NH"
        batch.repeaters.single { it.mode == RepeaterMode.FM }.rxTone shouldBe Tone.Ctcss(1000)
        batch.assignments.map { it.talkgroupNumber to it.timeslot } shouldContainExactlyInAnyOrder listOf(9 to Timeslot.TS2, 91 to Timeslot.TS1)
        batch.talkgroups.map { it.number to it.name } shouldContainExactlyInAnyOrder listOf(9 to "Local", 91 to "Worldwide")
        batch.simplex.single().freqHz shouldBe 146_520_000L
    }

    @Test
    fun `a file that is not a qdmr codeplug fails the run`() {
        shouldThrow<IllegalArgumentException> { import("not: [valid") }.message shouldContain "not valid YAML"
        shouldThrow<IllegalArgumentException> { import("version: 0.15.0\nzones: []\n") }.message shouldContain "no channels list"
    }

    @Test
    fun `frequencies and tones read in qdmr's forms`() {
        QdmrYamlReader.hertz("f", "439.5625 MHz") shouldBe 439_562_500L
        QdmrYamlReader.hertz("f", "146.52") shouldBe 146_520_000L
        QdmrYamlReader.hertz("f", "146520 kHz") shouldBe 146_520_000L
        QdmrYamlReader.tone(null) shouldBe null
        QdmrYamlReader.tone(mapOf("ctcss" to "67.0 Hz")) shouldBe Tone.Ctcss(670)
        QdmrYamlReader.tone(mapOf("dcs" to "i754")) shouldBe Tone.Dcs(754, inverted = true)
    }
}
