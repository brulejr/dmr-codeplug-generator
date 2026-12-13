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

package io.brulejr.plugins.target.qdmr

import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetContext
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.yaml.snakeyaml.Yaml
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * Step 1f: the qdmr YAML for made-up codeplugs matches the golden files byte for byte. On a
 * mismatch the actual output is left in `build/golden-actual/` to compare or copy over.
 */
class QdmrTargetPluginTest {

    private val plugin = QdmrTargetPlugin(QdmrTargetDatafill())

    @Test
    fun `mixed codeplug matches its golden`() = golden(QdmrSamples.MIXED, "mixed.yaml")

    @Test
    fun `minimal codeplug matches its golden`() = golden(QdmrSamples.MINIMAL, "minimal.yaml")

    @Test
    fun `every reference in the YAML names an object the file defines`() {
        val doc = Yaml().load<Map<String, Any?>>(QdmrYamlWriter().write(QdmrSamples.MIXED))
        val contacts = ids(doc["contacts"]) { (it["dmr"] as Map<*, *>)["id"] }
        val groupLists = ids(doc["groupLists"]) { it["id"] }
        val channels = list(doc["channels"]).map { (it["dmr"] ?: it["fm"]) as Map<*, *> }
        val channelIds = channels.map { it["id"] }.toSet()
        val scanLists = ids(doc["scanLists"]) { it["id"] }

        channels.mapNotNull { it["contact"] }.forEach { contacts.contains(it) shouldBe true }
        channels.mapNotNull { it["groupList"] }.forEach { groupLists.contains(it) shouldBe true }
        channels.mapNotNull { it["scanListRef"] }.forEach { scanLists.contains(it) shouldBe true }
        list(doc["groupLists"]).flatMap { it["contacts"] as List<*> }.forEach { contacts.contains(it) shouldBe true }
        list(doc["zones"]).flatMap { it["A"] as List<*> }.forEach { channelIds.contains(it) shouldBe true }
        list(doc["scanLists"]).flatMap { it["channels"] as List<*> }.forEach { channelIds.contains(it) shouldBe true }
        (doc["settings"] as Map<*, *>)["defaultID"] shouldBe "id1"
        channels.map { it["name"] } shouldContainExactly QdmrSamples.MIXED.channels.map { it.name }
    }

    @Test
    fun `write reports its files and counts`() {
        val (report, entries) = run(QdmrSamples.MIXED, emptySequence())

        report.files shouldContainExactly listOf("codeplug.yaml", "README.txt")
        report.counts shouldBe mapOf("channels" to 7, "zones" to 2, "scanLists" to 1, "rxGroupLists" to 2, "talkgroups" to 5)
        entries.shouldBeEmpty()
    }

    @Test
    fun `the README says to back up, write only codeplug yaml and stop at a Crit line`() {
        val files = linkedMapOf<String, ByteArrayOutputStream>()
        plugin.write(
            QdmrSamples.MIXED, emptySequence(),
            { name -> ByteArrayOutputStream().also { files[name] = it } }, context(mutableListOf(), QdmrTargetPlugin.D168UV),
        )
        val readme = files.getValue("README.txt").toString(Charsets.UTF_8)

        readme shouldContain "dmrconf read --radio=d168uv radio-backup.yaml"
        readme shouldContain "dmrconf write --radio=d168uv --verbose codeplug.yaml"
        readme shouldContain "\"Crit\""
        readme shouldContain "Give dmrconf only codeplug.yaml"
        readme.contains("write-db") shouldBe false
    }

    @Test
    fun `contacts go to the call-sign database, matching its golden, with a README`() {
        val files = linkedMapOf<String, ByteArrayOutputStream>()
        val contacts = sequenceOf(
            PrivateContact(1234501, "N0CALL", "Alex Sample", "Sampleton", "Vermont", "United States"),
            PrivateContact(1234502, "N1CALL", "Bo \"Quote\" O\\Neil", null, "Québec", "Canada"),
            PrivateContact(1234503, "N2CALL"),
        )

        val report = plugin.write(QdmrSamples.MINIMAL, contacts, { name -> ByteArrayOutputStream().also { files[name] = it } }, context(mutableListOf()))

        report.files shouldContainExactly listOf("codeplug.yaml", "callsign-db.json", "README.txt")
        report.counts["contacts"] shouldBe 3
        val db = files.getValue("callsign-db.json").toString(Charsets.UTF_8)
        db shouldBe javaClass.getResource("/golden/callsign-db.json")!!.readText()
        val users = (org.yaml.snakeyaml.Yaml().load<Map<String, Any?>>(db)["users"] as List<*>).map { it as Map<*, *> }
        users.map { it["callsign"] } shouldContainExactly listOf("N0CALL", "N1CALL", "N2CALL")
        users[1]["fname"] shouldBe "Bo \"Quote\" O\\Neil"
        val readme = files.getValue("README.txt").toString(Charsets.UTF_8)
        readme shouldContain "dmrconf write-db --radio=<radio> --id=1234567 --database=callsign-db.json"
        readme shouldContain "3 contacts"
        readme shouldContain "progress bar stays at 0%"
        readme shouldContain "Could not upload call-sign DB"
    }

    @Test
    fun `the DM-32UV profile holds 50,000 contacts and names its radio in the README`() {
        QdmrTargetPlugin.DM32UV.limits.maxContacts shouldBe 50_000
        plugin.deviceProfiles.map { it.id } shouldContainExactly listOf("qdmr-generic", "dm32uv", "d168uv", "radiofoundry")
        val files = linkedMapOf<String, ByteArrayOutputStream>()

        plugin.write(
            QdmrSamples.MINIMAL, sequenceOf(PrivateContact(1234501, "N0CALL")),
            { name -> ByteArrayOutputStream().also { files[name] = it } }, context(mutableListOf(), QdmrTargetPlugin.DM32UV),
        )

        files.getValue("README.txt").toString(Charsets.UTF_8) shouldContain "dmrconf write-db --radio=dm32uv --id=1234567 --database=callsign-db.json"
    }

    @Test
    fun `the GD-168 profile writes only low and high power and names d168uv in the README`() {
        val entries = mutableListOf<ReportEntry>()
        val files = linkedMapOf<String, ByteArrayOutputStream>()

        plugin.write(
            QdmrSamples.MIXED, sequenceOf(PrivateContact(1234501, "N0CALL")),
            { name -> ByteArrayOutputStream().also { files[name] = it } }, context(entries, QdmrTargetPlugin.D168UV),
        )

        val yaml = Yaml().load<Map<String, Any?>>(files.getValue("codeplug.yaml").toString(Charsets.UTF_8))
        val powers = list(yaml["channels"]).map { channel -> (channel.values.single() as Map<*, *>)["power"] }
        powers.toSet() shouldBe setOf("Low", "High")
        entries.filter { it.code == "POWER_MAPPED" }.map { it.subject }.toSet() shouldBe setOf("min power", "mid power", "max power")
        files.getValue("README.txt").toString(Charsets.UTF_8) shouldContain "dmrconf write-db --radio=d168uv --id=1234567 --database=callsign-db.json"
    }

    @Test
    fun `the RadioFoundry profile writes the editor's YAML, a RadioID users file and a README, matching their goldens`() {
        val entries = mutableListOf<ReportEntry>()
        val files = linkedMapOf<String, ByteArrayOutputStream>()
        val contacts = sequenceOf(
            PrivateContact(1234501, "N0CALL", "Alex Sample", "Sampleton", "Vermont", "United States"),
            PrivateContact(1234502, "N1CALL", "Bo \"Quote\", Jr", "Line\nBreak", "Québec", "Canada"),
            PrivateContact(1234503, "N2CALL"),
        )

        val report = plugin.write(
            QdmrSamples.MIXED, contacts, { name -> ByteArrayOutputStream().also { files[name] = it } },
            context(entries, QdmrTargetPlugin.RADIOFOUNDRY),
        )

        report.files shouldContainExactly listOf("codeplug.yaml", "radioid-users.csv", "README.txt")
        report.counts shouldBe mapOf("channels" to 7, "zones" to 2, "rxGroupLists" to 2, "talkgroups" to 5, "contacts" to 3)
        val mismatched = listOf(
            "radiofoundry.yaml" to "codeplug.yaml",
            "radioid-users.csv" to "radioid-users.csv",
            "radiofoundry-README.txt" to "README.txt",
        ).filterNot { (golden, file) -> matchesGolden(golden, files.getValue(file).toString(Charsets.UTF_8)) }
        mismatched.shouldBeEmpty()
        entries.map { it.code } shouldContainExactly listOf("SCAN_LISTS_DROPPED")
    }

    @Test
    fun `the RadioFoundry YAML keeps boot text in the boot block and has no scan lists`() {
        val files = linkedMapOf<String, ByteArrayOutputStream>()
        plugin.write(
            QdmrSamples.MIXED, emptySequence(), { name -> ByteArrayOutputStream().also { files[name] = it } },
            context(mutableListOf(), QdmrTargetPlugin.RADIOFOUNDRY),
        )
        val doc = Yaml().load<Map<String, Any?>>(files.getValue("codeplug.yaml").toString(Charsets.UTF_8))

        val settings = doc["settings"] as Map<*, *>
        (settings["boot"] as Map<*, *>)["message1"] shouldBe QdmrSamples.MIXED.settings.callsign
        settings.containsKey("introLine1") shouldBe false
        list(doc["scanLists"]).shouldBeEmpty()
        list(doc["channels"]).map { it.values.single() as Map<*, *> }.forEach { it.containsKey("scanListRef") shouldBe false }
    }

    @Test
    fun `the RadioFoundry README leaves out the contacts step when there are none`() {
        val files = linkedMapOf<String, ByteArrayOutputStream>()

        val report = plugin.write(
            QdmrSamples.MINIMAL, emptySequence(), { name -> ByteArrayOutputStream().also { files[name] = it } },
            context(mutableListOf(), QdmrTargetPlugin.RADIOFOUNDRY),
        )

        report.files shouldContainExactly listOf("codeplug.yaml", "README.txt")
        val readme = files.getValue("README.txt").toString(Charsets.UTF_8)
        readme shouldContain "3. Write to the radio."
        (readme.contains("radioid-users.csv")) shouldBe false
    }

    @Test
    fun `users CSV fields are quoted only when they must be`() {
        RadioIdUsersWriter.field("Sampleton") shouldBe "Sampleton"
        RadioIdUsersWriter.field("Bo, Jr") shouldBe "\"Bo, Jr\""
        RadioIdUsersWriter.field("Bo \"Q\"") shouldBe "\"Bo \"\"Q\"\"\""
        RadioIdUsersWriter.field("a\r\nb") shouldBe "a b"
    }

    @Test
    fun `other profiles keep every power level`() {
        val entries = mutableListOf<ReportEntry>()
        val yaml = ByteArrayOutputStream()

        plugin.write(QdmrSamples.MIXED, emptySequence(), { yaml }, context(entries, QdmrTargetPlugin.DM32UV))

        yaml.toString(Charsets.UTF_8) shouldContain "power: Mid"
        entries.filter { it.code == "POWER_MAPPED" }.shouldBeEmpty()
    }

    @Test
    fun `without contacts no call-sign database is written`() {
        val files = linkedMapOf<String, ByteArrayOutputStream>()

        val report = plugin.write(QdmrSamples.MINIMAL, emptySequence(), { name -> ByteArrayOutputStream().also { files[name] = it } }, context(mutableListOf()))

        files.keys shouldContainExactly setOf("codeplug.yaml", "README.txt")
        report.counts.containsKey("contacts") shouldBe false
    }

    @Test
    fun `frequencies, tones and names are written as qdmr reads them`() {
        QdmrYamlWriter.frequency(439_562_500) shouldBe "439.5625 MHz"
        QdmrYamlWriter.frequency(146_000_000) shouldBe "146.0 MHz"
        QdmrYamlWriter.frequency(123_456_780) shouldBe "123.45678 MHz"
        QdmrYamlWriter.tone(null) shouldBe "~"
        QdmrYamlWriter.tone(Tone.Ctcss(670)) shouldBe "{ctcss: 67.0 Hz}"
        QdmrYamlWriter.tone(Tone.Ctcss(2541)) shouldBe "{ctcss: 254.1 Hz}"
        QdmrYamlWriter.tone(Tone.Dcs(23)) shouldBe "{dcs: n023}"
        QdmrYamlWriter.tone(Tone.Dcs(754, inverted = true)) shouldBe "{dcs: i754}"
        QdmrYamlWriter.quote("Odd \"FM\" #2") shouldBe "\"Odd \\\"FM\\\" #2\""
        QdmrYamlWriter.quote("a\\b\tc") shouldBe "\"a\\\\b\\x09c\""
    }

    @Test
    fun `the generic device profile has no limits`() {
        QdmrTargetPlugin.GENERIC.limits.maxChannels shouldBe null
        QdmrTargetPlugin.GENERIC.limits.maxContacts shouldBe null
    }

    private fun golden(ir: CodeplugIR, name: String) {
        matchesGolden(name, String(write(ir), Charsets.UTF_8)) shouldBe true
    }

    /** Whether [actual] matches the golden file [name]; a mismatch is saved to build/golden-actual. */
    private fun matchesGolden(name: String, actual: String): Boolean {
        val expected = javaClass.getResource("/golden/$name")?.readText()
        if (actual == expected) return true
        val dir = Path.of("build", "golden-actual").also(Files::createDirectories)
        Files.writeString(dir.resolve(name), actual)
        return false
    }

    private fun write(ir: CodeplugIR): ByteArray {
        val bytes = ByteArrayOutputStream()
        plugin.write(ir, emptySequence(), { name -> if (name == "codeplug.yaml") bytes else ByteArrayOutputStream() }, context(mutableListOf()))
        return bytes.toByteArray()
    }

    private fun run(ir: CodeplugIR, contacts: Sequence<PrivateContact>) =
        mutableListOf<ReportEntry>().let { entries ->
            plugin.write(ir, contacts, { ByteArrayOutputStream() }, context(entries)) to entries
        }

    private fun context(entries: MutableList<ReportEntry>, profile: DeviceProfile = QdmrTargetPlugin.GENERIC) = object : TargetContext {
        override val params = ParameterValues()
        override val deviceProfile = profile
        override val report = ReportSink { entries += it }
    }

    private fun list(node: Any?): List<Map<*, *>> = (node as List<*>? ?: emptyList<Any>()).map { it as Map<*, *> }

    private fun ids(node: Any?, id: (Map<*, *>) -> Any?): Set<Any?> = list(node).map(id).toSet()
}
