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

package io.brulejr.plugins.target.dm32uvcps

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
import io.brulejr.pluginapi.target.WriteReport
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * Step 5c: the DM-32UV CPS CSV files for a made-up codeplug match the golden files byte for
 * byte. On a mismatch the actual output is left in `build/golden-actual/` to compare.
 */
class Dm32uvCpsTargetPluginTest {

    private val plugin = Dm32uvCpsTargetPlugin()

    @Test
    fun `the CSV files match the golden files`() {
        val files = write(CpsSamples.MIXED).first
        listOf("dmrids.csv", "talkgroups.csv", "rxgrouplist.csv", "channels.csv", "zones.csv", "scanlist.csv", "README.txt")
            .filterNot { name -> golden(name, files.getValue(name)) }
            .shouldBeEmpty()
    }

    @Test
    fun `every name a file refers to is defined in the file it refers to`() {
        val files = write(CpsSamples.MIXED).first
        val channels = rows(files, "channels.csv")
        val channelNames = channels.map { it[1] }
        val talkgroups = rows(files, "talkgroups.csv").map { it[1] }.toSet()
        val groupLists = rows(files, "rxgrouplist.csv")
        val scanLists = rows(files, "scanlist.csv")
        val radioNames = rows(files, "dmrids.csv").map { it[2] }.toSet()

        channelNames.toSet().size shouldBe channelNames.size
        channels.forEach { row ->
            row.size shouldBe 40
            if (row[21] != "None") talkgroups shouldContainAll listOf(row[21])
            if (row[22] != "None") groupLists.map { it[1] } shouldContainAll listOf(row[22])
            if (row[7] != "None") scanLists.map { it[1] } shouldContainAll listOf(row[7])
            radioNames shouldContainAll listOf(row[31])
        }
        groupLists.flatMap { members(it[2]) }.forEach { talkgroups shouldContainAll listOf(it) }
        rows(files, "zones.csv").flatMap { members(it[2]) }.forEach { channelNames shouldContainAll listOf(it) }
        scanLists.flatMap { members(it[10]) + it[7] }.forEach { channelNames shouldContainAll listOf(it) }
    }

    @Test
    fun `names are made plain, channel names never renamed, and each change is reported`() {
        val entries = mutableListOf<ReportEntry>()
        val files = write(CpsSamples.MIXED, entries = entries).first
        val names = rows(files, "channels.csv").map { it[1] }

        names shouldContainAll listOf("Odd FM #2", "2m Calling", "2m calling")
        files.filterKeys { it.endsWith(".csv") }.values.forEach { it shouldNotContain "\"" }
        entries.filter { it.code == "CPS_NAME" }.map { it.subject } shouldContainExactlyInAnyOrder listOf("Odd, \"FM\" | #2")
    }

    @Test
    fun `a channel name repeated anywhere, even only in case, is an error naming the count`() {
        val entries = mutableListOf<ReportEntry>()
        write(CpsSamples.MIXED, entries = entries)
        entries.filter { it.code == DuplicateChannelNames.CODE }.let { errors ->
            errors.map { it.severity }.toSet() shouldBe setOf(Severity.ERROR)
            errors.map { it.subject } shouldContainExactly listOf("2m Calling")
            errors.single().detail shouldStartWith "2 channels named \"2m Calling\": the CPS lists each zone's channels by name"
        }
    }

    @Test
    fun `a channel name repeated in another zone is written as it is, and is an error`() {
        val ir = CpsSamples.MIXED.let { sample ->
            sample.copy(channels = sample.channels.map { if (it.id == "r1-ts1-9990" || it.id == "s3") (it as DigitalChannel).copy(name = "Parrot") else it })
        }
        val entries = mutableListOf<ReportEntry>()
        val names = rows(write(ir, entries = entries).first, "channels.csv").map { it[1] }

        names.count { it == "Parrot" } shouldBe 2
        names.forEach { it shouldNotContain "~" }
        entries.filter { it.code == DuplicateChannelNames.CODE }.map { it.subject } shouldContainExactlyInAnyOrder listOf("Parrot", "2m Calling")
    }

    @Test
    fun `names that clash only once made plain text are caught`() {
        val ir = CpsSamples.MIXED.let { sample ->
            sample.copy(channels = sample.channels.map { if (it.id == "s3") (it as DigitalChannel).copy(name = "Odd FM #2") else it })
        }
        val entries = mutableListOf<ReportEntry>()
        write(ir, entries = entries)
        entries.filter { it.code == DuplicateChannelNames.CODE }.map { it.subject } shouldContain "Odd FM #2"
    }

    @Test
    fun `tones, bandwidth, timeslot and power use the CPS's spelling`() {
        val entries = mutableListOf<ReportEntry>()
        val channels = rows(write(CpsSamples.MIXED, entries = entries).first, "channels.csv").associateBy { it[1] }

        channels.getValue("Sample FM").let { listOf(it[5], it[6], it[8], it[32], it[33]) } shouldContainExactly
            listOf("High", "25KHz", "Allow TX", "100.0", "100.0")
        channels.getValue("Odd FM #2").let { listOf(it[5], it[6], it[32], it[33]) } shouldContainExactly
            listOf("Low", "12.5KHz", "D023I", "D023N")
        channels.getValue("Sample Local").let { listOf(it[2], it[3], it[4], it[8], it[23], it[24]) } shouldContainExactly
            listOf("Digital", "442.00000", "447.00000", "Always", "1", "Slot 2")
        channels.getValue("Sample Parrot")[5] shouldBe "Middle"
        channels.getValue("2m Calling")[5] shouldBe "Low"
        channels.getValue("DMR Simplex")[5] shouldBe "High"
        Dm32uvCpsWriter.tone(Tone.Ctcss(2541)) shouldBe "254.1"
        Dm32uvCpsWriter.tone(Tone.Ctcss(670)) shouldBe "67.0"
        entries.filter { it.code == "POWER_MAPPED" }.map { it.subject } shouldContainExactlyInAnyOrder
            listOf("min power", "max power")
    }

    @Test
    fun `channel settings reach their columns, and their defaults are the fixed values`() {
        val defaults = ParameterValues(mapOf("rxOnly" to false, "txAdmit" to "always", "squelch" to 3L, "talkaround" to true))
        write(CpsSamples.MIXED, settings = { defaults }).first shouldBe write(CpsSamples.MIXED).first

        val entries = mutableListOf<ReportEntry>()
        val set = mapOf(
            "Sample Local" to ParameterValues(mapOf("power" to "middle", "rxOnly" to true, "txAdmit" to "colorCodeFree", "squelch" to 5L)),
            "Sample FM" to ParameterValues(mapOf("txAdmit" to "colorCodeFree", "talkaround" to false)),
            "2m Calling" to ParameterValues(mapOf("txAdmit" to "channelFree", "power" to "high")),
        )
        val names = CpsSamples.MIXED.channels.associate { it.id to it.name }
        val channels = rows(write(CpsSamples.MIXED, entries = entries, settings = { set[names[it]] ?: defaults }).first, "channels.csv")
            .associateBy { it[1] }

        // Power, TX Admit, Squelch Level, Forbid TX.
        channels.getValue("Sample Local").let { listOf(it[5], it[8], it[10], it[12]) } shouldContainExactly listOf("Middle", "Color Code Free", "5", "1")
        // Talk around off writes Forbid Talkaround; on, or unset, leaves it 0.
        channels.getValue("Sample FM").let { listOf(it[8], it[10], it[12], it[14]) } shouldContainExactly listOf("Channel Free", "3", "0", "1")
        channels.getValue("Sample Local")[14] shouldBe "0"
        channels.getValue("2m Calling").let { listOf(it[5], it[8]) } shouldContainExactly listOf("High", "Channel Free")
        // 2m Calling is at minimum power: set to high, it isn't reported as mapped.
        entries.filter { it.code == "POWER_MAPPED" }.map { it.subject } shouldContainExactly listOf("max power")
        plugin.channelSettings(Dm32uvCpsTargetPlugin.DM32UV).map { it.key } shouldContainExactly listOf("power", "rxOnly", "txAdmit", "squelch", "talkaround")
    }

    @Test
    fun `contacts are streamed into the contacts file as plain text`() {
        val contacts = sequenceOf(
            PrivateContact(1234567, "N0CALL", "José Made-Up", "São Sampleton, East", "Vermont", "United States"),
            PrivateContact(7654321, "N0CALLXYZ", null, null, null, null),
        )
        val (files, report) = write(CpsSamples.MIXED, contacts)

        files.getValue("csvcontacts.csv") shouldBe
            "No.,ID,Repeater,Name,City,Province,Country,Remark,Type,Alert Call\n" +
            "1,1234567,N0CALL,Jose Made-Up,Sao Sampleton Ea,Vermont,United States,,Private Call,0\n" +
            "2,7654321,N0CALLXY,,,,,,Private Call,0\n"
        report.counts["contacts"] shouldBe 2
        report.files shouldContainAll listOf("csvcontacts.csv", "README.txt")
        files.getValue("README.txt") shouldContain "7. csvcontacts.csv     2 DMR contacts"
    }

    @Test
    fun `fifty thousand contacts are written without holding them`() {
        var made = 0
        val contacts = generateSequence(1) { it + 1 }.take(50_000).map { made++; PrivateContact(it, "N${it}X") }
        val (files, report) = write(CpsSamples.MIXED, contacts)

        report.counts["contacts"] shouldBe 50_000
        made shouldBe 50_000
        files.getValue("csvcontacts.csv").lineSequence().count { it.isNotEmpty() } shouldBe 50_001
    }

    @Test
    fun `no contacts means no contacts file`() {
        val (files, report) = write(CpsSamples.MIXED)

        files.keys shouldNotContain "csvcontacts.csv"
        report.counts.keys shouldNotContain "contacts"
        files.getValue("README.txt") shouldNotContain "csvcontacts.csv"
    }

    private fun write(
        ir: CodeplugIR,
        contacts: Sequence<PrivateContact> = emptySequence(),
        entries: MutableList<ReportEntry> = mutableListOf(),
        settings: ((String) -> ParameterValues)? = null,
    ): Pair<Map<String, String>, WriteReport> {
        val outputs = linkedMapOf<String, ByteArrayOutputStream>()
        val ctx = object : TargetContext {
            override val params = ParameterValues()
            override val deviceProfile = Dm32uvCpsTargetPlugin.DM32UV
            override val report = ReportSink { entries += it }
            override fun channelSettings(channelId: String) = settings?.invoke(channelId) ?: ParameterValues.EMPTY
        }
        val report = plugin.write(ir, contacts, { name -> ByteArrayOutputStream().also { outputs[name] = it } }, ctx)
        return outputs.mapValues { String(it.value.toByteArray(), Charsets.US_ASCII) } to report
    }

    private fun rows(files: Map<String, String>, name: String): List<List<String>> =
        files.getValue(name).lines().drop(1).filter { it.isNotEmpty() }.map { it.split(",") }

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
