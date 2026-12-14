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

package io.brulejr.plugins.source.anytoneimport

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
import io.brulejr.plugins.target.anytonecps.AnytoneCpsWriter
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Made-up AnyTone CPS exports (ADR-0041): one written by hand, and what `target-anytone-cps` writes. */
class AnytoneImportSourcePluginTest {
    private val plugin = AnytoneImportSourcePlugin(AnytoneImportDatafill())

    private class Context(private val bytes: ByteArray, params: Map<String, Any> = emptyMap()) : SourceContext {
        val warnings = mutableListOf<String>()
        override val params = ParameterValues(params)
        override val upload = object : SourceUpload {
            override val filename = "export.zip"
            override val contentType: String? = "application/zip"
            override fun open() = ByteArrayInputStream(bytes)
        }
        override val lastSuccessfulRun: Instant? = null
        override val http = SourceHttp { _, _ -> error("an import does not fetch") }
        override fun warn(message: String, line: Int?) {
            warnings += message
        }
    }

    private fun import(bytes: ByteArray, params: Map<String, Any> = emptyMap()): Pair<SourceBatch, List<String>> {
        val ctx = Context(bytes, params)
        return plugin.fetch(ctx) to ctx.warnings
    }

    private fun zip(files: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.ISO_8859_1))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun csv(vararg rows: List<String>): String = rows.joinToString("") { row -> row.joinToString(",", postfix = "\r\n") { "\"$it\"" } }

    /** Columns in another order than the GD-168's, with some left out, as a close variant might have them. */
    private val madeUp = mapOf(
        "Export/Channel.CSV" to csv(
            listOf("No.", "Channel Type", "Channel Name", "Transmit Frequency", "Receive Frequency", "Contact", "Contact Call Type", "Slot", "RX Color Code", "CTCSS/DCS Encode", "CTCSS/DCS Decode"),
            listOf("1", "D-Digital", "N1CALL Local", "447.00000", "442.00000", "Local", "Group Call", "2", "3", "Off", "Off"),
            listOf("2", "D+A TX D", "N1CALL WW", "447.00000", "442.00000", "Worldwide", "Group Call", "1", "3", "Off", "Off"),
            listOf("3", "D-Digital", "N1CALL Parrot", "447.00000", "442.00000", "Parrot", "Private Call", "2", "3", "Off", "Off"),
            listOf("4", "D-Digital", "N1CALL Mystery", "447.00000", "442.00000", "Mystery", "Group Call", "1", "3", "Off", "Off"),
            listOf("5", "A-Analog", "Hill FM", "146.34000", "146.94000", "Local", "Group Call", "1", "1", "100.0", "100.0"),
            listOf("6", "A+D TX A", "Odd DCS", "448.10000", "443.10000", "Local", "Group Call", "1", "1", "D023N", "D023I"),
            listOf("7", "A-Analog", "2m Calling", "146.52000", "146.52000", "Local", "Group Call", "1", "1", "Off", "Off"),
            listOf("8", "D-Digital", "DMR Simplex", "441.00000", "441.00000", "Local", "Group Call", "1", "1", "Off", "Off"),
            listOf("9", "A-Analog", "Bad Freq", "146.34000", "1o6.94", "Local", "Group Call", "1", "1", "Off", "Off"),
            listOf("10", "D-Digital", "Test Chan", "448.00000", "443.00000", "Local", "Group Call", "1", "1", "Off", "Off"),
        ),
        "Export/Zone.CSV" to csv(
            listOf("No.", "Zone Name", "Zone Channel Member", "A Channel", "B Channel"),
            listOf("1", "VT Sampleton", "N1CALL Local|N1CALL WW|N1CALL Parrot|N1CALL Mystery", "N1CALL Local", "N1CALL Local"),
            listOf("2", "FM", "Hill FM|Odd DCS|2m Calling", "Hill FM", "Hill FM"),
            listOf("3", "Testing", "Test Chan", "Test Chan", "Test Chan"),
        ),
        "Export/TalkGroups.CSV" to csv(
            listOf("No.", "Radio ID", "Name", "Call Type", "Call Alert"),
            listOf("1", "9", "Local", "Group Call", "None"),
            listOf("2", "91", "Worldwide", "Group Call", "None"),
            listOf("3", "9990", "Parrot", "Private Call", "None"),
        ),
        "Export/ScanList.CSV" to csv(listOf("No.", "Scan List Name"), listOf("1", "Ignored")),
        "Export/codeplug.LST" to "ignored",
    )

    @Test
    fun `a made-up export imports to repeaters, simplex channels and plans`() {
        val (batch, warnings) = import(zip(madeUp), mapOf(AnytoneImportSourcePlugin.SKIP_ZONES to "testing"))

        val dmr = batch.repeaters.single { it.mode == RepeaterMode.DMR }
        dmr.nativeKey shouldBe "442000000-447000000@VT/Sampleton"
        dmr.colorCode shouldBe 3
        dmr.city shouldBe "Sampleton"
        dmr.region shouldBe "VT"
        dmr.callsign shouldBe "N1CALL"
        dmr.network shouldBe "BrandMeister"
        batch.assignments shouldContainExactlyInAnyOrder listOf(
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

        warnings.single { it.startsWith("Bad Freq") } shouldContain "not a frequency"
        warnings.single { it.startsWith("left out") } shouldContain "Testing"
        warnings.single { it.contains("private contact") } shouldContain "1 channels"
        warnings.single { it.contains("mixed") } shouldContain "2 mixed"
        warnings.single { it.contains("not in TalkGroups.CSV") } shouldContain "Mystery"
    }

    @Test
    fun `what target-anytone-cps writes reads back to the same repeaters and talkgroups`() {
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
                AnalogChannel("r3", "Odd DCS", 443_100_000, 448_100_000, Power.LOW, Bandwidth.NARROW, rxTone = Tone.Dcs(23, inverted = true), txTone = Tone.Dcs(23)),
                AnalogChannel("s1", "2m Calling", 146_520_000, 146_520_000, Power.HIGH, Bandwidth.WIDE),
            ),
            zones = listOf(Zone("z1", "NH Elsewhere", listOf("r1-9", "r1-91")), Zone("z2", "FM", listOf("r2", "r3", "s1"))),
        )

        val (batch, _) = import(zip(AnytoneCpsWriter().write(ir)))

        batch.repeaters.map { Triple(it.rxHz, it.txHz, it.mode) } shouldContainExactlyInAnyOrder listOf(
            Triple(442_000_000L, 447_000_000L, RepeaterMode.DMR),
            Triple(146_940_000L, 146_340_000L, RepeaterMode.FM),
            Triple(443_100_000L, 448_100_000L, RepeaterMode.FM),
        )
        val dmr = batch.repeaters.single { it.mode == RepeaterMode.DMR }
        dmr.colorCode shouldBe 7
        dmr.region shouldBe "NH"
        batch.repeaters.single { it.name == "Hill FM" }.rxTone shouldBe Tone.Ctcss(1000)
        batch.repeaters.single { it.name == "Odd DCS" }.rxTone shouldBe Tone.Dcs(23, inverted = true)
        batch.assignments.map { it.talkgroupNumber to it.timeslot } shouldContainExactlyInAnyOrder listOf(9 to Timeslot.TS2, 91 to Timeslot.TS1)
        batch.talkgroups.map { it.number to it.name } shouldContainExactlyInAnyOrder listOf(9 to "Local", 91 to "Worldwide")
        batch.simplex.single().freqHz shouldBe 146_520_000L
    }

    @Test
    fun `a ZIP without Channel_CSV, or no ZIP at all, fails the run`() {
        val noChannels = madeUp.filterKeys { !it.endsWith("Channel.CSV") }
        shouldThrow<IllegalArgumentException> { import(zip(noChannels)) }.message shouldContain "no Channel.CSV"
        shouldThrow<IllegalArgumentException> { import(zip(mapOf("readme.txt" to "hi"))) }.message shouldContain "no .CSV files"
        shouldThrow<IllegalArgumentException> { import("No.,Channel Name\r\n".toByteArray()) }.message shouldContain "not a ZIP"
        val notAnytone = mapOf("Channel.CSV" to csv(listOf("Location", "Name", "Frequency"), listOf("1", "x", "146.52")))
        shouldThrow<IllegalArgumentException> { import(zip(notAnytone)) }.message shouldContain "no 'Channel Name' column"
    }

    @Test
    fun `a ZIP that unpacks past the limit fails the run`() {
        val small = AnytoneImportSourcePlugin(AnytoneImportDatafill(maxUnpackedBytes = 2048))
        val big = mapOf("Channel.CSV" to "x".repeat(4096))
        val ctx = Context(zip(big))
        shouldThrow<IllegalArgumentException> { small.fetch(ctx) }.message shouldContain "larger than"
    }

    @Test
    fun `files the import does not read are skipped without unpacking`() {
        val small = AnytoneImportSourcePlugin(AnytoneImportDatafill(maxUnpackedBytes = 8192))
        val withContacts = madeUp + ("Export/DigitalContactList.CSV" to "x".repeat(100_000))
        val ctx = Context(zip(withContacts))
        small.fetch(ctx).repeaters.size shouldBe 4
    }

    @Test
    fun `frequencies and tones read in the CPS's forms`() {
        AnytoneCsvReader.hertz("f", "448.57500") shouldBe 448_575_000L
        AnytoneCsvReader.hertz("f", "146.52") shouldBe 146_520_000L
        AnytoneCsvReader.tone("t", "Off") shouldBe null
        AnytoneCsvReader.tone("t", "") shouldBe null
        AnytoneCsvReader.tone("t", "67.0") shouldBe Tone.Ctcss(670)
        AnytoneCsvReader.tone("t", "D754I") shouldBe Tone.Dcs(754, inverted = true)
        shouldThrow<IllegalArgumentException> { AnytoneCsvReader.tone("t", "loud") }.message shouldContain "not a tone"
    }
}
