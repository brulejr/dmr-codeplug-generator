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

package io.brulejr.plugins.target.anytonecps

import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.naming.DuplicateChannelNames
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.TargetContext
import io.brulejr.pluginapi.target.TargetFile
import io.brulejr.pluginapi.target.WriteReport
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Step 5e: the GD-168 CPS CSV set for a made-up codeplug matches the golden files byte for
 * byte (ADR-0033), and a made-up base export is carried along. On a mismatch the actual
 * output is left in `build/golden-actual/` to compare.
 */
class AnytoneCpsTargetPluginTest {

    private val plugin = AnytoneCpsTargetPlugin()
    private val codeplugFiles = listOf("Channel.CSV", "RadioIDList.CSV", "Zone.CSV", "ScanList.CSV", "TalkGroups.CSV", "ReceiveGroupCallList.CSV")

    @Test
    fun `the CSV files, the LST and the README match the golden files`() {
        val (files, report) = write(AnytoneSamples.MIXED)

        (codeplugFiles + "codeplug.LST" + "README.txt").filterNot { name -> golden(name, files.getValue(name)) }.shouldBeEmpty()
        report.files shouldContainExactly codeplugFiles + "codeplug.LST" + "README.txt"
    }

    @Test
    fun `every file is ASCII with CRLF rows and quoted fields, and every name it refers to is defined`() {
        val files = write(AnytoneSamples.MIXED).first
        codeplugFiles.forEach { name ->
            val text = files.getValue(name)
            text.all { it.code in 0x0a..0x7e || it == '\r' } shouldBe true
            text.split("\r\n").dropLast(1).forEach { line -> (line.startsWith("\"") && line.endsWith("\"")) shouldBe true }
            text.replace("\r\n", "") shouldNotContain "\n"
        }
        val channels = rows(files, "Channel.CSV")
        val channelNames = channels.map { it[1] }
        val talkgroups = rows(files, "TalkGroups.CSV").map { it[2] }.toSet()
        val groupLists = rows(files, "ReceiveGroupCallList.CSV")
        val scanLists = rows(files, "ScanList.CSV")
        val radioNames = rows(files, "RadioIDList.CSV").map { it[2] }.toSet()

        channelNames.toSet().size shouldBe channelNames.size
        channels.forEach { row ->
            row.size shouldBe 61
            row[1].length shouldBeLessThanOrEqual 16
            talkgroups shouldContainAll listOf(row[9])
            radioNames shouldContainAll listOf(row[11])
            if (row[21] != "None") scanLists.map { it[1] } shouldContainAll listOf(row[21])
            if (row[22] != "None") groupLists.map { it[1] } shouldContainAll listOf(row[22])
        }
        groupLists.flatMap { members(it[2]) }.forEach { talkgroups shouldContainAll listOf(it) }
        rows(files, "Zone.CSV").forEach { zone -> (members(zone[2]) + zone[3] + zone[4]).forEach { channelNames shouldContainAll listOf(it) } }
        scanLists.flatMap { members(it[2]) }.forEach { channelNames shouldContainAll listOf(it) }
    }

    @Test
    fun `names are made plain and at most 16 characters, channel names never renamed, and each change is reported`() {
        val entries = mutableListOf<ReportEntry>()
        val files = write(AnytoneSamples.MIXED, entries = entries).first
        val names = rows(files, "Channel.CSV").map { it[1] }

        names shouldContainAll listOf("Odd FM #2", "2m Calling", "2m calling")
        names.forEach { it.length shouldBeLessThanOrEqual 16 }
        entries.filter { it.code == "CPS_NAME" }.map { it.subject } shouldContainExactlyInAnyOrder listOf("Odd, \"FM\" | #2")
    }

    @Test
    fun `a channel name repeated anywhere, even only in case, is an error, and the names are written as they are`() {
        val ir = AnytoneSamples.MIXED.let { sample ->
            sample.copy(channels = sample.channels.map { if (it.id == "r1-ts1-9990" || it.id == "s3") (it as DigitalChannel).copy(name = "Parrot") else it })
        }
        val entries = mutableListOf<ReportEntry>()
        val names = rows(write(ir, entries = entries).first, "Channel.CSV").map { it[1] }

        names.count { it == "Parrot" } shouldBe 2
        names.forEach { it shouldNotContain "~" }
        val errors = entries.filter { it.code == DuplicateChannelNames.CODE }
        errors.map { it.severity }.toSet() shouldBe setOf(Severity.ERROR)
        errors.map { it.subject } shouldContainExactlyInAnyOrder listOf("Parrot", "2m Calling")
        errors.first { it.subject == "Parrot" }.detail shouldContain "2 channels named \"Parrot\""
    }

    @Test
    fun `tones, bandwidth, slot, color code and power use the CPS's spelling`() {
        val entries = mutableListOf<ReportEntry>()
        val channels = rows(write(AnytoneSamples.MIXED, entries = entries).first, "Channel.CSV").associateBy { it[1] }

        channels.getValue("Sample FM").let { listOf(it[4], it[5], it[6], it[7], it[8], it[9], it[12]) } shouldContainExactly
            listOf("A-Analog", "High", "25K", "100.0", "100.0", "Local", "Off")
        channels.getValue("Odd FM #2").let { listOf(it[5], it[6], it[7], it[8]) } shouldContainExactly listOf("Low", "12.5K", "D023I", "D023N")
        channels.getValue("Sample Local").let { listOf(it[2], it[3], it[4], it[6], it[9], it[12], it[19], it[20], it[22], it[60]) } shouldContainExactly
            listOf("442.00000", "447.00000", "D-Digital", "12.5K", "Local", "Always", "1", "2", "Local", "1")
        channels.getValue("Sample Parrot").let { listOf(it[5], it[9], it[10]) } shouldContainExactly listOf("Middle", "Parrot", "Private Call")
        channels.getValue("2m Calling")[5] shouldBe "Low"
        channels.getValue("DMR Simplex").let { listOf(it[5], it[10], it[19], it[60]) } shouldContainExactly listOf("Turbo", "All Call", "15", "15")
        AnytoneText.tone(Tone.Ctcss(2541)) shouldBe "254.1"
        AnytoneText.tone(Tone.Ctcss(670)) shouldBe "67.0"
        AnytoneText.tone(null) shouldBe "Off"
        entries.filter { it.code == "POWER_MAPPED" }.map { it.subject } shouldContainExactly listOf("min power")
    }

    @Test
    fun `contacts are streamed into DigitalContactList, which the LST lists as file 15`() {
        val contacts = sequenceOf(
            PrivateContact(1234567, "N0CALL", "José Made-Up Longname", "São Sampleton, East", "Vermont", "United States"),
            PrivateContact(7654321, "N0CALLXYZ"),
        )
        val (files, report) = write(AnytoneSamples.MIXED, contacts)

        files.getValue("DigitalContactList.CSV") shouldBe
            "\"No.\",\"Radio ID\",\"Callsign\",\"Name\",\"City\",\"State\",\"Country\",\"Remarks\",\"Call Type\",\"Call Alert\"\r\n" +
            "\"1\",\"1234567\",\"N0CALL\",\"Jose Made-Up Lon\",\"Sao Sampleton Ea\",\"Vermont\",\"United States\",\"\",\"Private Call\",\"None\"\r\n" +
            "\"2\",\"7654321\",\"N0CALLXY\",\"\",\"\",\"\",\"\",\"\",\"Private Call\",\"None\"\r\n"
        report.counts["contacts"] shouldBe 2
        files.getValue("codeplug.LST") shouldContain "15,\"DigitalContactList.CSV\"\r\n"
        files.getValue("codeplug.LST") shouldContain "7\r\n"
        files.getValue("README.txt") shouldContain "holds 2 DMR contacts"
    }

    @Test
    fun `two hundred thousand contacts are written without holding them`() {
        var made = 0
        val contacts = generateSequence(1) { it + 1 }.take(200_000).map { made++; PrivateContact(it, "N${it % 1000}X") }
        val (files, report) = write(AnytoneSamples.MIXED, contacts)

        report.counts["contacts"] shouldBe 200_000
        made shouldBe 200_000
        files.getValue("DigitalContactList.CSV").split("\r\n").count { it.isNotEmpty() } shouldBe 200_001
    }

    @Test
    fun `a codeplug without talkgroups gets Local for its channels' Contact`() {
        val entries = mutableListOf<ReportEntry>()
        val analogOnly = AnytoneSamples.MIXED.copy(
            channels = AnytoneSamples.MIXED.channels.filterIsInstance<io.brulejr.pluginapi.ir.AnalogChannel>(),
            zones = emptyList(),
            rxGroupLists = emptyList(),
            talkgroups = emptyList(),
        )
        val files = write(analogOnly, entries = entries).first

        rows(files, "TalkGroups.CSV") shouldBe listOf(listOf("1", "9", "Local", "Group Call", "None"))
        rows(files, "Channel.CSV").map { it[9] }.toSet() shouldBe setOf("Local")
        entries.map { it.code } shouldContainAll listOf("TALKGROUP_ADDED")
    }

    @Test
    fun `a base export's settings files and numbering are kept, and the generated files replace its own`() {
        val entries = mutableListOf<ReportEntry>()
        val base = zip(
            "export/made-up.LST" to "6\r\n0,\"Channel.CSV\"\r\n1,\"RadioIDList.CSV\"\r\n4,\"AnalogAddressBook.CSV\"\r\n" +
                "15,\"DigitalContactList.CSV\"\r\n21,\"OptionalSetting.CSV\"\r\n22,\"AlertTone.CSV\"\r\n",
            "export/Channel.CSV" to "\"base channels\"\r\n",
            "export/RadioIDList.CSV" to "\"base ids\"\r\n",
            "export/AnalogAddressBook.CSV" to "\"made-up book\"\r\n",
            "export/DigitalContactList.CSV" to "\"made-up contacts\"\r\n",
            "export/OptionalSetting.CSV" to "\"made-up settings\"\r\n",
        )
        val (files, report) = write(AnytoneSamples.MIXED, entries = entries, base = base)

        files.getValue("codeplug.LST") shouldBe "9\r\n0,\"Channel.CSV\"\r\n1,\"RadioIDList.CSV\"\r\n4,\"AnalogAddressBook.CSV\"\r\n" +
            "15,\"DigitalContactList.CSV\"\r\n21,\"OptionalSetting.CSV\"\r\n2,\"Zone.CSV\"\r\n3,\"ScanList.CSV\"\r\n" +
            "5,\"TalkGroups.CSV\"\r\n8,\"ReceiveGroupCallList.CSV\"\r\n"
        files.getValue("Channel.CSV") shouldNotContain "base channels"
        files.getValue("RadioIDList.CSV") shouldContain "1234567"
        files.getValue("AnalogAddressBook.CSV") shouldBe "\"made-up book\"\r\n"
        files.getValue("OptionalSetting.CSV") shouldBe "\"made-up settings\"\r\n"
        // The recipe has no contacts, so the base export's are kept.
        files.getValue("DigitalContactList.CSV") shouldBe "\"made-up contacts\"\r\n"
        files.getValue("README.txt") shouldContain "base export's DMR contacts are kept"
        entries.filter { it.code == "BASE_FILE_MISSING" }.map { it.subject } shouldContainExactly listOf("AlertTone.CSV")
        entries.map { it.code } shouldContainAll listOf("BASE_EXPORT_USED")
        report.files shouldContainAll listOf("AnalogAddressBook.CSV", "OptionalSetting.CSV", "DigitalContactList.CSV", "codeplug.LST")
    }

    @Test
    fun `with contacts, the generated contacts replace the base export's`() {
        val base = zip(
            "made-up.LST" to "2\r\n0,\"Channel.CSV\"\r\n15,\"DigitalContactList.CSV\"\r\n",
            "DigitalContactList.CSV" to "\"made-up contacts\"\r\n",
        )
        val files = write(AnytoneSamples.MIXED, sequenceOf(PrivateContact(1234567, "N0CALL")), base = base).first

        files.getValue("DigitalContactList.CSV") shouldContain "\"1234567\",\"N0CALL\""
        files.getValue("DigitalContactList.CSV") shouldNotContain "made-up contacts"
    }

    @Test
    fun `a base export without an LST is ignored with a warning, and unsafe names are not copied`() {
        val entries = mutableListOf<ReportEntry>()
        val files = write(AnytoneSamples.MIXED, entries = entries, base = zip("Channel.CSV" to "\"x\"\r\n")).first
        entries.map { it.code } shouldContainAll listOf("BASE_EXPORT_IGNORED")
        files.getValue("codeplug.LST").split("\r\n").first() shouldBe "6"

        entries.clear()
        val unsafe = zip("a.LST" to "1\r\n4,\"../evil.CSV\"\r\n", "../evil.CSV" to "x")
        val written = write(AnytoneSamples.MIXED, entries = entries, base = unsafe).first
        written.keys.filter { "evil" in it }.shouldBeEmpty()
        entries.filter { it.code == "BASE_FILE_SKIPPED" }.map { it.subject } shouldContainExactly listOf("../evil.CSV")
    }

    @Test
    fun `no contacts and no base export means no contacts file`() {
        val (files, report) = write(AnytoneSamples.MIXED)

        files.keys shouldNotContain "DigitalContactList.CSV"
        report.counts.keys shouldNotContain "contacts"
        files.getValue("codeplug.LST") shouldNotContain "DigitalContactList"
    }

    @Test
    fun `channel settings reach their columns, and their defaults are the fixed values`() {
        val defaults = ParameterValues(mapOf("rxOnly" to false, "txAdmit" to "always"))
        write(AnytoneSamples.MIXED, settings = { defaults }).first shouldBe write(AnytoneSamples.MIXED).first

        val entries = mutableListOf<ReportEntry>()
        val set = mapOf(
            "r1-ts2-9" to ParameterValues(mapOf("power" to "turbo", "rxOnly" to true, "txAdmit" to "colorCodeFree")),
            "r1-ts1-91" to ParameterValues(mapOf("txAdmit" to "channelFree")),
            "r2" to ParameterValues(mapOf("txAdmit" to "colorCodeFree")),
            "s1" to ParameterValues(mapOf("power" to "middle")),
        )
        val files = write(AnytoneSamples.MIXED, entries = entries, settings = { set[it] ?: defaults }).first
        val rows = rows(files, "Channel.CSV").associateBy { it[1] }

        // Transmit Power, Busy Lock/TX Permit, PTT Prohibit.
        rows.getValue("Sample Local").let { listOf(it[5], it[12], it[23]) } shouldContainExactly listOf("Turbo", "Same Color Code", "On")
        rows.getValue("Sample WW").let { listOf(it[12], it[23]) } shouldContainExactly listOf("Channel Free", "Off")
        rows.getValue("Sample FM")[12] shouldBe "Busy"
        rows.getValue("2m Calling")[5] shouldBe "Middle"
        // 2m Calling is at minimum power, but set: not reported as mapped.
        entries.none { it.code == "POWER_MAPPED" } shouldBe true
        plugin.channelSettings(AnytoneCpsTargetPlugin.GD168).map { it.key } shouldContainExactly listOf("power", "rxOnly", "txAdmit")
    }

    private fun write(
        ir: CodeplugIR,
        contacts: Sequence<PrivateContact> = emptySequence(),
        entries: MutableList<ReportEntry> = mutableListOf(),
        base: ByteArray? = null,
        settings: ((String) -> ParameterValues)? = null,
    ): Pair<Map<String, String>, WriteReport> {
        val outputs = linkedMapOf<String, ByteArrayOutputStream>()
        val ctx = object : TargetContext {
            override val params = ParameterValues()
            override val deviceProfile = AnytoneCpsTargetPlugin.GD168
            override val report = ReportSink { entries += it }
            override fun channelSettings(channelId: String) = settings?.invoke(channelId) ?: ParameterValues.EMPTY
            override fun file(key: String): TargetFile? = if (key == AnytoneCpsTargetPlugin.BASE_EXPORT && base != null) {
                object : TargetFile {
                    override val filename = "made-up-export.zip"
                    override val contentType = "application/zip"
                    override val size = base.size.toLong()
                    override fun open(): InputStream = ByteArrayInputStream(base)
                }
            } else {
                null
            }
        }
        val report = plugin.write(ir, contacts, { name -> ByteArrayOutputStream().also { outputs[name] = it } }, ctx)
        return outputs.mapValues { String(it.value.toByteArray(), Charsets.US_ASCII) } to report
    }

    private fun zip(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            files.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.US_ASCII))
                zip.closeEntry()
            }
        }
    }.toByteArray()

    /** The rows after the header, each split into its quoted fields. */
    private fun rows(files: Map<String, String>, name: String): List<List<String>> =
        files.getValue(name).split("\r\n").drop(1).filter { it.isNotEmpty() }.map { it.removeSurrounding("\"").split("\",\"") }

    private fun members(text: String): List<String> = text.split("|").filter { it.isNotEmpty() }

    /** Whether [actual] matches the golden file; if not, [actual] is kept in `build/golden-actual/`. */
    private fun golden(name: String, actual: String): Boolean {
        val expected = javaClass.getResource("/golden/$name")?.readText()
        if (actual != expected) {
            val dir = Path.of("build", "golden-actual").also(Files::createDirectories)
            Files.writeString(dir.resolve(name), actual)
        }
        return actual == expected
    }
}
