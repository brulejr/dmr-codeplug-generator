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

package io.brulejr.plugins.target.cpeditor

import io.brulejr.pluginapi.codeplug.ChannelGrouping
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.naming.DuplicateChannelNames
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.TargetContext
import io.brulejr.pluginapi.target.TargetFile
import io.brulejr.pluginapi.target.WriteReport
import io.brulejr.plugins.source.cpeditorimport.CpeditorJsonReader
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * Step 5f: the DB25-D CPEditor codeplug for a made-up codeplug and a made-up base matches the
 * golden files (ADR-0034), keeps the base's settings, and reads back through the CPEditor import
 * to the same repeaters. On a mismatch the actual output is left in `build/golden-actual/`.
 */
class CpeditorTargetPluginTest {

    private val plugin = CpeditorTargetPlugin()
    private val mapper = JsonMapper()
    private val base: ByteArray = javaClass.getResource("/base-db25d.json")!!.readBytes()

    @Test
    fun `the codeplug and the README match the golden files`() {
        val (files, report) = write(CpeditorSamples.MIXED)

        listOf("codeplug.json", "README.txt").filterNot { golden(it, files.getValue(it)) }.shouldBeEmpty()
        report.files shouldContainExactly listOf("codeplug.json", "README.txt")
    }

    @Test
    fun `every setting of the base is kept, and only the codeplug's own sections, radio name and DMR ID change`() {
        val entries = mutableListOf<ReportEntry>()
        val out = mapper.readTree(write(CpeditorSamples.MIXED, entries = entries).first.getValue("codeplug.json"))
        val before = mapper.readTree(base)

        out.propertyNames().toList() shouldContainExactly before.propertyNames().toList()
        val replaced = setOf("Contacts", "RX groups", "Scan lists", "Zones", "Basic parameters", "APRS")
        before.propertyNames().filterNot { it in replaced }.forEach { key -> out.get(key) shouldBe before.get(key) }
        out.get("Basic parameters").let { basic ->
            basic.get("Radio name").asString() shouldBe "N0CALL"
            basic.get("DMR ID").asInt() shouldBe 1234567
            basic.get("Language") shouldBe before.get("Basic parameters").get("Language")
        }
        out.get("APRS").get("DMR channels").items().map { it.get("Zone ID").asInt() to it.get("APRS TG").asInt() } shouldContainExactly
            listOf(65535 to 0, 65535 to 9)
        entries.map { it.code } shouldContainExactlyInAnyOrder listOf("CPE_NAME", "CPE_NAME", "CPE_NAME", "CPE_NAME", DuplicateChannelNames.CODE, "POWER_MAPPED", "POWER_MAPPED", "POWER_MAPPED", "APRS_CHANNEL_RESET")
    }

    @Test
    fun `the CPEditor import reads the codeplug back to the same repeaters, simplex channels and talkgroups`() {
        val text = write(CpeditorSamples.MIXED).first.getValue("codeplug.json")
        val warnings = mutableListOf<String>()
        val channels = CpeditorJsonReader().read(text) { w, _ -> warnings += w }
        val batch = ChannelGrouping("BrandMeister", emptyList<String>()).group(channels) { w, _ -> warnings += w }

        batch.repeaters.map { listOf(it.rxHz, it.txHz, it.mode, it.colorCode, it.rxTone, it.txTone) } shouldContainExactlyInAnyOrder listOf(
            listOf(442_000_000L, 447_000_000L, RepeaterMode.DMR, 1, null, null),
            listOf(146_940_000L, 146_340_000L, RepeaterMode.FM, null, Tone.Ctcss(1000), Tone.Ctcss(1000)),
            listOf(445_512_500L, 440_512_500L, RepeaterMode.FM, null, Tone.Dcs(23, inverted = true), Tone.Dcs(23)),
        )
        batch.simplex.map { it.freqHz } shouldContainExactlyInAnyOrder listOf(146_520_000L, 146_550_000L, 441_000_000L)
        batch.assignments.map { it.talkgroupNumber to it.timeslot } shouldContainExactlyInAnyOrder listOf(9 to Timeslot.TS2, 91 to Timeslot.TS1)
    }

    @Test
    fun `names are plain and at most 10 characters, and every name a record refers to is defined`() {
        val out = mapper.readTree(write(CpeditorSamples.MIXED).first.getValue("codeplug.json"))
        val zones = out.get("Zones").items()
        val channels = zones.flatMap { zone -> zone.get("Channels").items().map { zone.get("Name").asString() to it } }
        val contacts = out.get("Contacts").items().map { it.get("Name").asString() }
        val groups = out.get("RX groups").items().map { it.get("Name").asString() }
        val scans = out.get("Scan lists").items().map { it.get("Name").asString() }

        (channels.map { it.second.get("Name").asString() } + zones.map { it.get("Name").asString() } + contacts + groups + scans).forEach { name ->
            name.length shouldBeLessThanOrEqual 10
            name.all { it.code in 0x20..0x7e } shouldBe true
        }
        contacts.toSet().size shouldBe contacts.size
        channels.forEach { (_, channel) ->
            channel.text("Contact Name").let { if (it != "OFF") contacts shouldContain it }
            channel.text("RXGroup Name").let { if (it != "OFF") groups shouldContain it }
            channel.text("Scan List Name").let { if (it != "OFF") scans shouldContain it }
        }
        out.get("RX groups").items().flatMap { it.get("Contacts").items().map(JsonNode::asString) }.forEach { contacts shouldContain it }
        out.get("Scan lists").items().flatMap { it.get("Selected channels").items() }.forEach { member ->
            channels.map { (zone, channel) -> zone to channel.text("Name") } shouldContain (member.text("Group") to member.text("Channel"))
        }
    }

    @Test
    fun `a channel name repeated in other zones is fine, and a repeat within a zone is an error, never renamed`() {
        val entries = mutableListOf<ReportEntry>()
        val ir = CpeditorSamples.MIXED.let { sample ->
            sample.copy(
                channels = sample.channels.map { if (it.id == "s3") (it as DigitalChannel).copy(name = "Parrot") else it }
                    .map { if (it.id == "r1-ts1-9990") (it as DigitalChannel).copy(name = "Parrot") else it },
            )
        }
        val zones = mapper.readTree(write(ir, entries = entries).first.getValue("codeplug.json")).get("Zones").items()
        val names = zones.associate { zone -> zone.text("Name") to zone.get("Channels").items().map { it.text("Name") } }

        names.getValue("Repeaters") shouldContain "Parrot"
        names.getValue("Simplex") shouldContainExactly listOf("2m Calling", "2m calling", "Parrot")
        entries.filter { it.code == "CPE_NAME" }.map { it.subject } shouldNotContain "Parrot"
        entries.filter { it.code == DuplicateChannelNames.CODE }.let { errors ->
            errors.map { it.subject } shouldContainExactly listOf("2m Calling")
            errors.single().severity shouldBe Severity.ERROR
            errors.single().detail shouldContain "2 channels named \"2m Calling\" in zone \"Simplex\""
        }
    }

    @Test
    fun `channel values use CPEditor's spelling`() {
        val channels = mapper.readTree(write(CpeditorSamples.MIXED).first.getValue("codeplug.json")).get("Zones")
            .flatMap { it.get("Channels").items() }.associateBy { it.text("Name") }
        fun fields(name: String, vararg keys: String) = keys.map { channels.getValue(name).get(it).asString() }

        fields("Sample Lcl", "Type", "Rx Freq", "Tx Power", "DMR Mode", "TS Rx", "RX CC", "Contact Name", "RXGroup Name", "Bandwidth") shouldContainExactly
            listOf("DIGITAL", "442000000", "HIGH", "Double Slot", "TS2", "1", "Local", "Local", "12.5KHz")
        fields("Sample FM", "Type", "Tx Power", "Bandwidth", "Tone Type Tx", "Tone Tx", "Contact Name", "Scan List Name") shouldContainExactly
            listOf("ANALOG", "HIGH", "25KHz", "CTCSS", "100.0", "OFF", "FM")
        fields("Odd \"FM|#2", "Tx Power", "Bandwidth", "Tone Type Rx", "Tone Rx", "Tone Type Tx", "Tone Tx") shouldContainExactly
            listOf("LOW", "12.5KHz", "DCS", "023I", "DCS", "023")
        fields("2m Calling", "Tx Power", "DMR Mode") shouldContainExactly listOf("LOW", "Simplex")
        fields("DMR Smplx", "Tx Power", "DMR Mode", "RX CC", "Contact Name") shouldContainExactly listOf("HIGH", "Simplex", "15", "All Call")
        channels.getValue("Sample Lcl").get("Rx Freq").isNumber shouldBe true
    }

    @Test
    fun `channels in no zone go to an added zone, as CPEditor keeps every channel in a zone`() {
        val entries = mutableListOf<ReportEntry>()
        val ir = CpeditorSamples.MIXED.let { it.copy(zones = it.zones.map { z -> z.copy(channelIds = z.channelIds - "s2" - "r2") }) }
        val zones = mapper.readTree(write(ir, entries = entries).first.getValue("codeplug.json")).get("Zones").items()

        zones.map { it.text("Name") } shouldContainExactly listOf("Repeaters", "Simplex", "Other")
        zones.last().get("Channels").items().map { it.text("Name") to it.get("ID").asInt() } shouldContainExactly listOf("Sample FM" to 1, "2m calling" to 2)
        entries.single { it.code == "ZONE_ADDED" }.subject shouldBe "Other"
    }

    @Test
    fun `talkgroups and private contacts share the contact list, cut to its 2000 entries`() {
        val entries = mutableListOf<ReportEntry>()
        val contacts = sequenceOf(PrivateContact(1234567, "N0CALL", "Made Up")) +
            generateSequence(2_000_000) { it + 1 }.take(2_500).map { PrivateContact(it, "N${it % 10_000}ABC") }
        val (files, report) = write(CpeditorSamples.MIXED, contacts, entries)
        val list = mapper.readTree(files.getValue("codeplug.json")).get("Contacts").items()

        list.size shouldBe 2000
        list.take(6).map { listOf(it.get("ID").asInt(), it.text("Name"), it.get("DMR ID").asInt(), it.text("Type")) } shouldContainExactly listOf(
            listOf(1, "Local", 9, "Group"),
            listOf(2, "Worldwide", 91, "Group"),
            listOf(3, "TAC 310", 310, "Group"),
            listOf(4, "Parrot", 9990, "Private"),
            listOf(5, "All Call", 16777215, "All"),
            listOf(6, "N0CALL", 1234567, "Private"),
        )
        report.counts["contacts"] shouldBe 1995
        entries.single { it.code == "CONTACTS_CUT" }.subject shouldBe "506 contacts"
        files.getValue("README.txt") shouldContain "1995 DMR contacts"
    }

    @Test
    fun `without a base codeplug, or with one that is not CPEditor's, the codeplug is refused`() {
        shouldThrow<IllegalStateException> { write(CpeditorSamples.MIXED, base = null) }.message shouldContain "Base codeplug"
        shouldThrow<IllegalArgumentException> { write(CpeditorSamples.MIXED, base = "{\"Zones\": []}".toByteArray()) }.message shouldContain "not a CPEditor codeplug"
        shouldThrow<IllegalArgumentException> { write(CpeditorSamples.MIXED, base = "not json".toByteArray()) }.message shouldContain "not valid JSON"
    }

    @Test
    fun `a base from another radio is used with a warning`() {
        val entries = mutableListOf<ReportEntry>()
        write(CpeditorSamples.MIXED, entries = entries, base = String(base).replace("DB_25D", "DB_40D").toByteArray())

        entries.single { it.code == "BASE_MODEL" }.subject shouldBe "DB_40D"
    }

    private fun JsonNode.text(field: String): String = get(field).asString()

    private fun JsonNode.items(): List<JsonNode> = (0 until size()).map { get(it) }

    @Test
    fun `channel settings reach their keys, and their defaults are the fixed values`() {
        val defaults = ParameterValues(mapOf("rxOnly" to false))
        write(CpeditorSamples.MIXED, settings = { defaults }).first shouldBe write(CpeditorSamples.MIXED).first

        val entries = mutableListOf<ReportEntry>()
        val set = mapOf(
            "r1-ts2-9" to ParameterValues(mapOf("power" to "low", "rxOnly" to true)),
            "s1" to ParameterValues(mapOf("power" to "high", "rxOnly" to false)),
        )
        val out = mapper.readTree(write(CpeditorSamples.MIXED, entries = entries, settings = { set[it] ?: defaults }).first.getValue("codeplug.json"))
        // A channel is written in each of its zones, each copy with its settings.
        val channels = out.get("Zones").flatMap { it.get("Channels") }.groupBy { it.get("Name").asString() }

        channels.getValue("Sample Lcl").map { listOf(it.get("Tx Power").asString(), it.get("Rx only").asString()) }.toSet() shouldBe
            setOf(listOf("LOW", "ON"))
        channels.filterKeys { it.startsWith("2m") }.values.flatten().map { it.get("Tx Power").asString() }.toSet() shouldBe setOf("HIGH")
        // 2m Calling is at minimum power, but set: not reported as mapped.
        entries.filter { it.code == "POWER_MAPPED" }.map { it.subject }.contains("min power") shouldBe false
        plugin.channelSettings(CpeditorTargetPlugin.DB25D).map { it.key } shouldBe listOf("power", "rxOnly")
    }

    private fun write(
        ir: CodeplugIR,
        contacts: Sequence<PrivateContact> = emptySequence(),
        entries: MutableList<ReportEntry> = mutableListOf(),
        base: ByteArray? = this.base,
        settings: ((String) -> ParameterValues)? = null,
    ): Pair<Map<String, String>, WriteReport> {
        val outputs = linkedMapOf<String, ByteArrayOutputStream>()
        val ctx = object : TargetContext {
            override val params = ParameterValues()
            override val deviceProfile = CpeditorTargetPlugin.DB25D
            override val report = ReportSink { entries += it }
            override fun channelSettings(channelId: String) = settings?.invoke(channelId) ?: ParameterValues.EMPTY
            override fun file(key: String): TargetFile? = if (key == CpeditorTargetPlugin.BASE_CODEPLUG && base != null) {
                object : TargetFile {
                    override val filename = "made-up-base.json"
                    override val contentType = "application/json"
                    override val size = base.size.toLong()
                    override fun open(): InputStream = ByteArrayInputStream(base)
                }
            } else {
                null
            }
        }
        val report = plugin.write(ir, contacts, { name -> ByteArrayOutputStream().also { outputs[name] = it } }, ctx)
        return outputs.mapValues { String(it.value.toByteArray(), Charsets.UTF_8) } to report
    }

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
