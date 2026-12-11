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
    fun `write reports its file and counts`() {
        val (report, entries) = run(QdmrSamples.MIXED, emptySequence())

        report.files shouldContainExactly listOf("codeplug.yaml")
        report.counts shouldBe mapOf("channels" to 7, "zones" to 2, "scanLists" to 1, "rxGroupLists" to 2, "talkgroups" to 5)
        entries.shouldBeEmpty()
    }

    @Test
    fun `contacts are not written into the codeplug and the report says so`() {
        val contacts = sequenceOf(PrivateContact(1234568, "N0CALM"), PrivateContact(1234569, "N0CALN"))

        val (_, entries) = run(QdmrSamples.MINIMAL, contacts)

        entries shouldHaveSize 1
        entries.single().code shouldBe "CONTACTS_NOT_WRITTEN"
        entries.single().subject shouldBe "2 contacts"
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
        plugin.deviceProfiles.map(DeviceProfile::id) shouldContainExactly listOf("qdmr-generic")
        plugin.deviceProfiles.single().limits.maxChannels shouldBe null
    }

    private fun golden(ir: CodeplugIR, name: String) {
        val actual = String(write(ir), Charsets.UTF_8)
        val expected = javaClass.getResource("/golden/$name")!!.readText()
        if (actual != expected) {
            val dir = Path.of("build", "golden-actual").also(Files::createDirectories)
            Files.writeString(dir.resolve(name), actual)
        }
        actual shouldBe expected
    }

    private fun write(ir: CodeplugIR): ByteArray {
        val bytes = ByteArrayOutputStream()
        plugin.write(ir, emptySequence(), { bytes }, context(mutableListOf()))
        return bytes.toByteArray()
    }

    private fun run(ir: CodeplugIR, contacts: Sequence<PrivateContact>) =
        mutableListOf<ReportEntry>().let { entries ->
            plugin.write(ir, contacts, { ByteArrayOutputStream() }, context(entries)) to entries
        }

    private fun context(entries: MutableList<ReportEntry>) = object : TargetContext {
        override val params = ParameterValues()
        override val deviceProfile = QdmrTargetPlugin.GENERIC
        override val report = ReportSink { entries += it }
    }

    private fun list(node: Any?): List<Map<*, *>> = (node as List<*>? ?: emptyList<Any>()).map { it as Map<*, *> }

    private fun ids(node: Any?, id: (Map<*, *>) -> Any?): Set<Any?> = list(node).map(id).toSet()
}
