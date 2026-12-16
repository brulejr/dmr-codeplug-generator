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

import io.brulejr.TestcontainersConfiguration
import io.brulejr.security.TestLogins
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/** Step 12a: a radio layer's radio-only channel settings, end to end on the DM-32UV CPS target (ADR-0047). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class ChannelSettingsIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice = login("alice-$tag")
    private val bob = login("bob-$tag")
    private val dm32uv = "target-dm32uv-cps/dm32uv"
    private val gd168 = "target-qdmr/d168uv"
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n" +
        "repeater,Peak,N2CALL,147.3000,147.9000,FM,,100.0,100.0,Testville,NH,US,,\n"
    private val source = source()
    private val recipe = recipe()
    private val channels: Map<String, String> =
        preview(dm32uv)["channels"].toList().associate { it["name"].asString() to it["id"].asString() }
    private val ridge = channels.getValue("Ridge")
    private val peak = channels.getValue("Peak")
    private val ridgeZone: String = preview(dm32uv)["zones"].toList().first { zone -> zone["channelIds"].toList().any { it.asString() == ridge } }["id"].asString()

    @Test
    fun `without settings the files are as before, and the radio lists its settings`() {
        val before = generate().getValue(dm32uv)
        val spec = json.readTree(
            mockMvc.get("/api/recipes/$recipe/codeplug/edits/settings/spec") { with(alice); param("layer", dm32uv) }
                .andExpect { status { isOk() } }.andReturn().response.contentAsString,
        ).toList()
        spec.map { it["key"].asString() } shouldContainExactly listOf("power", "rxOnly", "txAdmit", "squelch", "talkaround")
        spec.first { it["key"].asString() == "power" }["options"].toList().map { it["value"].asString() } shouldContainExactly listOf("low", "middle", "high")
        spec.first { it["key"].asString() == "squelch" }["default"].asString() shouldBe "3"

        // Setting a value and clearing it again leaves nothing behind.
        put("radio", """{"squelch": "5"}""").andExpect { status { isOk() } }
        put("radio", """{"squelch": null}""").andExpect { status { isOk() } }
        edits(dm32uv)["radioSettings"].isEmpty shouldBe true
        generate().getValue(dm32uv) shouldBe before
        // The run page says every channel has the defaults.
        val card = generateRuns().getValue(dm32uv).card
        card shouldContain "None set: every channel has the radio"
        card shouldContain "RX only: off, TX admit: Always, Squelch level: 3, Talk around: on"

    }

    @Test
    fun `radio, zone and channel values reach channels csv, the narrower winning`() {
        put("radio", """{"squelch": "5", "power": "low"}""").andExpect { status { isOk() } }
        put("zones/$ridgeZone", """{"rxOnly": "true", "squelch": "7"}""").andExpect { status { isOk() } }
        put("channels/$ridge", """{"squelch": "2", "power": "middle", "txAdmit": "channelFree"}""").andExpect { status { isOk() } }

        val edits = edits(dm32uv)
        edits["radioSettings"]["squelch"].asString() shouldBe "5"
        edits["zoneSettings"][ridgeZone]["rxOnly"].asString() shouldBe "true"
        edits["settings"][ridge]["power"].asString() shouldBe "middle"

        val run = generateRuns().getValue(dm32uv)
        val rows = rows(run.files.getValue("channels.csv"))
        // Power, TX Admit, Squelch Level, Forbid TX.
        rows.getValue("Ridge").let { listOf(it[5], it[8], it[10], it[12]) } shouldContainExactly listOf("Middle", "Channel Free", "2", "1")
        val peakZoned = preview(dm32uv)["zones"].toList().first { zone -> zone["channelIds"].toList().any { it.asString() == peak } }["id"].asString() == ridgeZone
        rows.getValue("Peak").let { listOf(it[5], it[10], it[12]) } shouldContainExactly
            if (peakZoned) listOf("Low", "7", "1") else listOf("Low", "5", "0")
        rows.values.single { it[2] == "Digital" }.let { listOf(it[5], it[8], it[10], it[12]) } shouldContainExactly listOf("Low", "Always", "5", "0")

        val settingEntries = run.entries.filter { it["code"].asString() == "SETTING" }
        settingEntries.map { it["stage"].asString() }.toSet() shouldBe setOf("edit:$dm32uv")
        settingEntries.map { it["detail"].asString() } shouldContain "RX only: on for ${if (peakZoned) 2 else 1} ${if (peakZoned) "channels" else "channel"} of zone ${zoneName(ridgeZone)}"

        // The run's codeplug keeps each channel's effective settings (step 12b).
        val kept = run.codeplug["channels"].toList().single { it["id"].asString() == ridge }["settings"]
        listOf(kept["Power"].asString(), kept["TX admit"].asString(), kept["Squelch level"].asString(), kept["RX only"].asString()) shouldBe
            listOf("Middle", "Channel free", "2", "on")

        // The run page's Codeplug card tells what the settings did, at its top.
        run.card shouldContain "Radio settings"
        run.card shouldContain " set</span>"
        run.card shouldContain "RX only: on for"

        // Another radio's files don't change.
        generateRuns().getValue(gd168).files.values.joinToString().let { it shouldContain "Ridge" }
    }

    @Test
    fun `an unknown key or a bad value is refused by name, and nothing is saved`() {
        val refused = errors(put("radio", """{"squelch": "12", "volume": "3", "power": "max"}"""))
        refused["squelch"].asString() shouldContain "9"
        refused["volume"].asString() shouldContain "not a setting"
        refused["power"].asString() shouldContain "low, middle, high"
        errors(put("radio", "{}"))["settings"].asString() shouldContain "rxOnly"
        // The common layer has none.
        errors(
            mockMvc.put("/api/recipes/$recipe/codeplug/edits/settings/radio") {
                with(alice); with(csrf()); param("layer", "common")
                contentType = MediaType.APPLICATION_JSON; content = """{"squelch": "5"}"""
            },
        )["layer"].asString() shouldContain "common"
        edits(dm32uv)["radioSettings"].isEmpty shouldBe true

        // A viewer of a shared recipe cannot set them.
        mockMvc.put("/api/recipes/$recipe/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        mockMvc.put("/api/recipes/$recipe/codeplug/edits/settings/radio") {
            with(bob); with(csrf()); param("layer", dm32uv)
            contentType = MediaType.APPLICATION_JSON; content = """{"squelch": "5"}"""
        }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `a value for a gone channel or zone is kept and reported`() {
        put("channels/no-such-channel", """{"rxOnly": "true"}""").andExpect { status { isOk() } }
        put("zones/no-such-zone", """{"squelch": "4"}""").andExpect { status { isOk() } }

        val run = generateRuns().getValue(dm32uv)
        val unused = run.entries.filter { it["code"].asString() == "EDIT_UNUSED" }.map { it["subject"].asString() }
        unused shouldContain "no-such-channel"
        unused shouldContain "no-such-zone"
        edits(dm32uv)["settings"] shouldContainKeyNode "no-such-channel"
        edits(dm32uv)["zoneSettings"] shouldContainKeyNode "no-such-zone"
    }

    private infix fun JsonNode.shouldContainKeyNode(key: String) = properties().associate { it.key to it.value } shouldContainKey key

    private fun zoneName(zoneId: String): String =
        preview(dm32uv)["zones"].toList().first { it["id"].asString() == zoneId }["name"].asString()

    private fun put(path: String, body: String): ResultActionsDsl =
        mockMvc.put("/api/recipes/$recipe/codeplug/edits/settings/$path") {
            with(alice); with(csrf()); param("layer", dm32uv)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun errors(result: ResultActionsDsl): JsonNode =
        json.readTree(result.andExpect { status { isBadRequest() } }.andReturn().response.contentAsString)["errors"]

    private fun edits(layer: String): JsonNode =
        json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug/edits") { with(alice); param("layer", layer) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    private fun preview(view: String): JsonNode =
        json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", view) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    /** channels.csv's rows by channel name. */
    private fun rows(text: String): Map<String, List<String>> =
        text.lines().drop(1).filter { it.isNotEmpty() }.map { it.split(",") }.associateBy { it[1] }

    private fun login(name: String): OidcLoginRequestPostProcessor =
        TestLogins.operator(name).also { login ->
            mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
        }

    private fun source(): Long {
        val id = json.readTree(
            mockMvc.post("/api/sources") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up $tag", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.multipart("/api/sources/$id/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", csv.toByteArray()))
            with(alice); with(csrf())
        }.andExpect { status { isCreated() } }
        return id
    }

    private fun recipe(): Long = json.readTree(
        mockMvc.post("/api/recipes") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Channel settings $tag", "targets": ["$dm32uv", "$gd168"], "sourceIds": [$source]}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
    )["id"].asLong()

    private fun generate(): Map<String, String> = generateRuns().mapValues { (_, run) -> run.files.entries.joinToString("\n") { it.value } }

    /** A run's files by name, without the report, and its report entries. */
    private data class Run(val files: Map<String, String>, val entries: List<JsonNode>, val codeplug: JsonNode, val card: String)

    /** A fresh generation of every target, by target. */
    private fun generateRuns(): Map<String, Run> {
        val runs = json.readTree(
            mockMvc.post("/api/recipes/$recipe/generations") { with(alice); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        ).toList()
        return runs.associate { started ->
            val runId = started["id"].asLong()
            var run: JsonNode = started
            repeat(200) {
                if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) return@repeat
                Thread.sleep(100)
                run = json.readTree(mockMvc.get("/api/generations/$runId") { with(alice) }.andReturn().response.contentAsString)
            }
            run["status"].asString() shouldBe "SUCCEEDED"
            val bytes = mockMvc.get("/api/generations/$runId/artifact") { with(alice) }.andReturn().response.contentAsByteArray
            val files = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                generateSequence { zip.nextEntry }.filterNot { it.name.startsWith("report.") }
                    .associate { it.name.substringAfterLast('/') to zip.readAllBytes().toString(Charsets.UTF_8) }
            }
            val report = json.readTree(mockMvc.get("/api/generations/$runId/report") { with(alice) }.andReturn().response.contentAsString)
            val codeplug = json.readTree(mockMvc.get("/api/generations/$runId/codeplug") { with(alice) }.andReturn().response.contentAsString)
            val card = mockMvc.get("/generations/$runId/codeplug") { with(alice); header("HX-Request", "true") }.andReturn().response.contentAsString
            "${run["targetPluginId"].asString()}/${run["deviceProfileId"].asString()}" to Run(files, report["entries"].toList(), codeplug, card)
        }
    }
}
