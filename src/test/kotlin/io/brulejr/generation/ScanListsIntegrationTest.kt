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
import io.kotest.matchers.nulls.shouldBeNull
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
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/** Step 15a: the Scan lists transform's groupings, filters and rules in a recipe's chain, its views and files (ADR-0050). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class ScanListsIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice: OidcLoginRequestPostProcessor = TestLogins.operator("alice-$tag").also { login ->
        mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
    }
    private val qdmr = "target-qdmr/qdmr-generic"

    /** A DMR repeater with one talkgroup (its channel named TG 9990), and two FM repeaters in another state. */
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n" +
        "repeater,Peak,N2CALL,147.3000,147.9000,FM,,100.0,100.0,Testville,NH,US,,\n"
    private val networkLists = mapOf("mode" to "network", "exclude" to "TG 9990", "rules" to "^FM$ => Analog\n# a comment")
    private val recipe = recipe()

    private fun recipe(): Long {
        val source = json.readTree(
            mockMvc.post("/api/sources") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up $tag", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.multipart("/api/sources/$source/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", csv.toByteArray()))
            with(alice); with(csrf())
        }.andExpect { status { isCreated() } }
        val id = json.readTree(
            mockMvc.post("/api/recipes") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Scan lists $tag", "targets": ["$qdmr"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        putTransforms(id, chain(networkLists)).andExpect { status { isOk() } }
        return id
    }

    /** Zones and Channels at their defaults (zones by site, DMR channels named by talkgroup), then Scan lists with [params]. */
    private fun chain(params: Map<String, String>): String = json.writeValueAsString(
        listOf(
            mapOf("pluginId" to "transform-zones"),
            mapOf("pluginId" to "transform-names"),
            mapOf("pluginId" to "transform-scan-lists", "params" to params),
        ),
    )

    private fun putTransforms(id: Long, body: String): ResultActionsDsl = mockMvc.put("/api/recipes/$id/transforms") {
        with(alice); with(csrf())
        contentType = MediaType.APPLICATION_JSON
        content = body
    }

    private fun preview(): JsonNode = json.readTree(
        mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", "common") }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
    )

    private fun scanListOf(node: JsonNode): Map<String, String?> =
        node["channels"].toList().associate { it["name"].asString() to it["scanList"]?.takeUnless(JsonNode::isNull)?.asString() }

    @Test
    fun `lists by network leave out filtered channels, are renamed, keep their ids, and are reported`() {
        val common = preview()
        common["scanLists"].toList().map { it["name"].asString() to it["id"].asString() } shouldContainExactly listOf("Analog" to "scan-fm")
        val lists = scanListOf(common)
        lists["Ridge"] shouldBe "Analog"
        lists["Peak"] shouldBe "Analog"
        lists["TG 9990"].shouldBeNull()

        val entries = common["entries"].toList().map { "${it["code"].asString()} ${it["subject"].asString()}" }
        entries shouldContain "SCAN_LIST_FILTERED 1 channel"
        entries shouldContain "RENAME_RULE line 1: ^FM$ => Analog"
    }

    @Test
    fun `with one list per zone, the zone, mode and name filters pick zones and channels`() {
        putTransforms(recipe, chain(mapOf("mode" to "perZone", "zones" to "^NH", "modes" to "fm", "include" to "^R"))).andExpect { status { isOk() } }
        val common = preview()
        common["scanLists"].toList().map { it["name"].asString() } shouldContainExactly listOf("NH Testville")
        scanListOf(common) shouldBe mapOf("TG 9990" to null, "Ridge" to "NH Testville", "Peak" to null)
    }

    @Test
    fun `two lists renamed alike stay two lists, and the radio's fit tells them apart`() {
        putTransforms(recipe, chain(mapOf("rules" to "^.*$ => Same"))).andExpect { status { isOk() } }
        val common = preview()
        common["scanLists"].toList().map { it["name"].asString() } shouldContainExactly listOf("Same", "Same")
        common["scanLists"].toList().map { it["id"].asString() }.toSet().size shouldBe 2
        common["entries"].toList().map { it["code"].asString() } shouldContain "RENAME_SCAN_LIST_CLASH"

        val radio = json.readTree(
            mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", qdmr) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
        )["scanLists"].toList().map { it["name"].asString() }
        radio.size shouldBe 2
        radio.toSet().size shouldBe 2
    }

    @Test
    fun `a generation writes the renamed list`() {
        val yaml = qdmrCodeplug()
        yaml shouldContain "scanLists:"
        yaml shouldContain "name: \"Analog\""
    }

    @Test
    fun `bad patterns and rules are refused when saving, by field, and nothing is saved`() {
        val refused = putTransforms(recipe, chain(mapOf("include" to "[", "rules" to "VT :: a => b")))
            .andExpect { status { isBadRequest() } }.andReturn().response.contentAsString
        val errors = json.readTree(refused)["errors"]
        errors["transforms[2].params.include"].asString() shouldContain "is not a valid pattern"
        errors["transforms[2].params.rules"].asString() shouldContain "line 1: only channel rules take limits before ::"
        transforms()[2]["params"]["exclude"].asString() shouldBe "TG 9990"

        // The step's form refuses the same way, with the error by the field.
        val html = mockMvc.post("/recipes/$recipe/transforms/2") {
            with(alice); with(csrf())
            header("HX-Request", "true")
            param("param.mode", "perZone")
            param("param.modes", "all")
            param("param.zones", "(VT")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        html shouldContain "is-invalid"
        html shouldContain "Only zones matching is not a valid pattern"
        transforms()[2]["params"]["mode"].asString() shouldBe "network"
    }

    @Test
    fun `a channel's scan list edit finds a renamed list by its new name`() {
        putTransforms(recipe, chain(mapOf("rules" to "^(.*)$ => \$1 Scan"))).andExpect { status { isOk() } }
        val before = preview()
        before["scanLists"].toList().map { it["name"].asString() to it["id"].asString() } shouldContainExactly
            listOf("VT Sampleton Scan" to "scan-vt-sampleton", "NH Testville Scan" to "scan-nh-testville")

        val dmr = before["channels"].toList().single { it["name"].asString() == "TG 9990" }["id"].asString()
        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/$dmr") {
            with(alice); with(csrf()); param("layer", "common")
            contentType = MediaType.APPLICATION_JSON
            content = """{"scanList": "nh testville scan"}"""
        }.andExpect { status { isOk() } }
        val after = preview()
        val nh = after["scanLists"].toList().single { it["id"].asString() == "scan-nh-testville" }
        nh["channelIds"].toList().map { it.asString() } shouldContain dmr
        after["scanLists"].toList().map { it["id"].asString() } shouldContainExactly listOf("scan-nh-testville")
        scanListOf(after)["TG 9990"] shouldBe "NH Testville Scan"
    }

    private fun transforms(): List<JsonNode> =
        json.readTree(mockMvc.get("/api/recipes/$recipe") { with(alice) }.andReturn().response.contentAsString)["spec"]["transforms"].toList()

    /** A fresh generation's qdmr YAML. */
    private fun qdmrCodeplug(): String {
        val runs = json.readTree(
            mockMvc.post("/api/recipes/$recipe/generations") { with(alice); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        ).toList()
        val runId = runs.single { it["targetPluginId"].asString() == "target-qdmr" }["id"].asLong()
        repeat(200) {
            val run = json.readTree(mockMvc.get("/api/generations/$runId") { with(alice) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) {
                run["status"].asString() shouldBe "SUCCEEDED"
                val bytes = mockMvc.get("/api/generations/$runId/artifact") { with(alice) }.andReturn().response.contentAsByteArray
                return ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                    generateSequence { zip.nextEntry }.first { it.name == "codeplug.yaml" }.let { zip.readAllBytes().toString(Charsets.UTF_8) }
                }
            }
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }
}
