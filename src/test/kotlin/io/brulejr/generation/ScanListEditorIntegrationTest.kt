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
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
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
import org.springframework.test.web.servlet.delete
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

/** Step 15b: the editor's scan list layout through the API and the Edits tab (ADR-0050, decisions 7 to 12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class ScanListEditorIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private fun login(name: String): OidcLoginRequestPostProcessor = TestLogins.operator(name).also { login ->
        mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
    }
    private val alice = login("alice-$tag")
    private val bob = login("bob-$tag")
    private val qdmr = "target-qdmr/qdmr-generic"
    private val dm32uv = "target-dm32uv-cps/dm32uv"
    private val radiofoundry = "target-qdmr/radiofoundry"

    /** One DMR repeater (its channel TG 9990) in VT, two FM ones in NH: zones and scan lists VT Sampleton and NH Testville. */
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n" +
        "repeater,Peak,N2CALL,147.3000,147.9000,FM,,100.0,100.0,Testville,NH,US,,\n"
    private var source = 0L
    private val recipe = recipe()
    private val ids: Map<String, String> = preview()["channels"].toList().associate { it["name"].asString() to it["id"].asString() }
    private val hill = ids.getValue("TG 9990")
    private val ridge = ids.getValue("Ridge")
    private val peak = ids.getValue("Peak")

    private fun recipe(): Long {
        source = json.readTree(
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
                content = """{"name": "Scan layout $tag", "targets": ["$qdmr", "$dm32uv", "$radiofoundry"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.put("/api/recipes/$id/transforms") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """[{"pluginId": "transform-zones"}, {"pluginId": "transform-names"}, {"pluginId": "transform-scan-lists"}]"""
        }.andExpect { status { isOk() } }
        return id
    }

    private fun preview(view: String = "common"): JsonNode = json.readTree(
        mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", view) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
    )

    private fun lists(node: JsonNode = preview()): List<Pair<String, List<String>>> =
        node["scanLists"].toList().map { it["name"].asString() to it["channelIds"].toList().map { id -> id.asString() } }

    private fun scanListOf(node: JsonNode = preview()): Map<String, String?> =
        node["channels"].toList().associate { it["name"].asString() to it["scanList"]?.takeUnless(JsonNode::isNull)?.asString() }

    private fun edits(layer: String = "common"): JsonNode = json.readTree(
        mockMvc.get("/api/recipes/$recipe/codeplug/edits") { with(alice); param("layer", layer) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
    )

    private fun putLayout(body: String, layer: String = "common", who: OidcLoginRequestPostProcessor = alice): ResultActionsDsl =
        mockMvc.put("/api/recipes/$recipe/codeplug/edits/scan-lists") {
            with(who); with(csrf()); param("layer", layer)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun form(path: String, vararg params: Pair<String, String>, who: OidcLoginRequestPostProcessor = alice): ResultActionsDsl =
        mockMvc.post("/recipes/$recipe/codeplug/edit$path") {
            with(who); with(csrf())
            header("HX-Request", "true")
            params.forEach { (k, v) -> param(k, v) }
        }

    private fun entries(node: JsonNode = preview()): List<String> = node["entries"].toList().map { "${it["code"].asString()} ${it["subject"].asString()}" }

    @Test
    fun `a laid-out layout shows in the views and the generated scan lists, in its order`() {
        lists().map { it.first to it.second.toSet() } shouldContainExactly listOf("VT Sampleton" to setOf(hill), "NH Testville" to setOf(ridge, peak))
        putLayout(
            """{"scanLists": [{"id": "scan-nh-testville", "name": "Hills", "channelIds": ["$peak", "$ridge"]},
                {"id": "scan-vt-sampleton", "name": "Sampleton", "channelIds": ["$hill"]}]}""",
        ).andExpect { status { isOk() } }
        lists() shouldContainExactly listOf("Hills" to listOf(peak, ridge), "Sampleton" to listOf(hill))
        scanListOf() shouldBe mapOf("TG 9990" to "Sampleton", "Ridge" to "Hills", "Peak" to "Hills")
        entries() shouldContain "EDIT_SCAN_LISTS 2 scan lists"
        edits()["scanLists"].toList().map { it["name"].asString() } shouldContainExactly listOf("Hills", "Sampleton")

        val yaml = qdmrCodeplug()
        val section = yaml.substringAfter("scanLists:")
        section shouldContain "\"Hills\""
        (section.indexOf("\"Hills\"") < section.indexOf("\"Sampleton\"")) shouldBe true
    }

    @Test
    fun `starting a layout keeps every channel's list and takes over the scan list field edits`() {
        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/$peak") {
            with(alice); with(csrf()); param("layer", "common")
            contentType = MediaType.APPLICATION_JSON
            content = """{"scanList": "Mine", "name": "Peak Top"}"""
        }.andExpect { status { isOk() } }
        form("/scan-lists/scan-vt-sampleton/name", "name" to "Sampleton", "zone" to "").andExpect { status { isOk() } }

        scanListOf() shouldBe mapOf("TG 9990" to "Sampleton", "Ridge" to "NH Testville", "Peak Top" to "Mine")
        val stored = edits()
        stored["channels"][peak].properties().map { it.key } shouldContainExactly listOf("name")
        stored["scanLists"].toList().map { it["name"].asString() } shouldContainExactly listOf("Sampleton", "NH Testville", "Mine")
    }

    @Test
    fun `the scan list cell moves a channel between lists, to none and to a new list`() {
        form("/scan-lists", "name" to "Spare", "zone" to "").andExpect { status { isOk() } }
        val html = form("/channels/$ridge/scan-list", "from" to "scan-nh-testville", "to" to "vt sampleton", "zone" to "")
            .andExpect { status { isOk() } }.andReturn().response.contentAsString
        html shouldContain "id=\"editor-scan-lists\""
        scanListOf()["Ridge"] shouldBe "VT Sampleton"

        form("/channels/$ridge/scan-list", "from" to "scan-vt-sampleton", "to" to "", "zone" to "").andExpect { status { isOk() } }
        scanListOf()["Ridge"] shouldBe null
        edits()["unscanned"].toList().map { it.asString() } shouldContain ridge

        form("/channels/$ridge/scan-list", "from" to "", "to" to "Brand New", "zone" to "").andExpect { status { isOk() } }
        scanListOf()["Ridge"] shouldBe "Brand New"

        // The API's scan list field moves the channel in the layout too.
        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/$peak") {
            with(alice); with(csrf()); param("layer", "common")
            contentType = MediaType.APPLICATION_JSON
            content = """{"scanList": "Spare"}"""
        }.andExpect { status { isOk() } }
        lists().toMap()["Spare"] shouldBe listOf(peak)
        edits()["channels"].has(peak) shouldBe false
    }

    @Test
    fun `the grid filters by scan list and moves channels within it`() {
        putLayout("""{"scanLists": [{"id": "scan-nh-testville", "name": "NH Testville", "channelIds": ["$ridge", "$peak"]}], "unscanned": ["$hill"]}""")
            .andExpect { status { isOk() } }
        val grid = mockMvc.get("/recipes/$recipe/codeplug/edit/grid") { with(alice); param("zone", "scan:scan-nh-testville") }
            .andExpect { status { isOk() } }.andReturn().response.contentAsString
        grid shouldContain "value=\"scan:scan-nh-testville\" selected"
        grid shouldContain "Move Peak up in the scan list"
        grid shouldNotContain "row-$hill"

        form("/channels/$peak/scan-list/move", "delta" to "-1", "zone" to "scan:scan-nh-testville").andExpect { status { isOk() } }
        lists() shouldContainExactly listOf("NH Testville" to listOf(peak, ridge))
    }

    @Test
    fun `channels new to the layout join their transformed list, or none, with a warning`() {
        putLayout("""{"scanLists": [{"id": "scan-nh-testville", "name": "NH Testville", "channelIds": ["$ridge"]}]}""").andExpect { status { isOk() } }
        lists() shouldContainExactly listOf("NH Testville" to listOf(ridge, peak))
        scanListOf()["TG 9990"] shouldBe null
        val found = preview()["entries"].toList().filter { it["code"].asString() == "EDIT_NEW_CHANNEL" }
        found.map { it["subject"].asString() to it["severity"].asString() } shouldContainExactly listOf("TG 9990" to "WARN", "Peak" to "WARN")
    }

    @Test
    fun `an emptied list is left out of the codeplug but kept in the layout`() {
        putLayout(
            """{"scanLists": [{"id": "scan-nh-testville", "name": "NH Testville", "channelIds": ["$ridge", "$peak"]},
                {"id": "scan-empty", "name": "Empty", "channelIds": []}], "unscanned": ["$hill"]}""",
        ).andExpect { status { isOk() } }
        lists().map { it.first } shouldContainExactly listOf("NH Testville")
        entries() shouldContain "EDIT_EMPTIED Empty"
        edits()["scanLists"].toList().map { it["name"].asString() } shouldContain "Empty"
    }

    @Test
    fun `bad names and a radio layout past its limits are refused by name`() {
        val duplicate = putLayout("""{"scanLists": [{"id": "a", "name": "Same", "channelIds": []}, {"id": "b", "name": "same", "channelIds": []}]}""")
            .andExpect { status { isBadRequest() } }.andReturn().response.contentAsString
        json.readTree(duplicate)["errors"]["scanLists.name"].asString() shouldContain "must differ from list to list"

        val radio = preview(dm32uv)["scanLists"].toList().map { it["id"].asString() }
        val long = putLayout(
            """{"scanLists": [{"id": "${radio.first()}", "name": "A much longer name", "channelIds": ["$hill", "$ridge", "$peak"]}]}""",
            layer = dm32uv,
        ).andExpect { status { isBadRequest() } }.andReturn().response.contentAsString
        json.readTree(long)["errors"]["scanList"].asString() shouldContain "longer than the 11 characters"
        edits(dm32uv)["scanLists"].isNull shouldBe true
    }

    @Test
    fun `a radio without scan lists has no panel and refuses a layout`() {
        val common = mockMvc.get("/recipes/$recipe/edits") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        common shouldContain "data-section=\"scan-lists\""
        val page = mockMvc.get("/recipes/$recipe/edits") { with(alice); param("layer", radiofoundry) }
            .andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldNotContain "data-section=\"scan-lists\""
        val refused = putLayout("""{"scanLists": []}""", layer = radiofoundry).andExpect { status { isBadRequest() } }.andReturn().response.contentAsString
        json.readTree(refused)["errors"]["scanLists"].asString() shouldContain "not something this radio has"
    }

    @Test
    fun `undoing the layout brings back the transformer's lists`() {
        putLayout("""{"scanLists": [{"id": "scan-x", "name": "Only", "channelIds": ["$hill"]}]}""").andExpect { status { isOk() } }
        lists().map { it.first } shouldContainExactly listOf("Only")
        mockMvc.delete("/api/recipes/$recipe/codeplug/edits/scan-lists") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        lists().map { it.first } shouldContainExactly listOf("VT Sampleton", "NH Testville")

        putLayout("""{"scanLists": [{"id": "scan-x", "name": "Only", "channelIds": ["$hill"]}]}""").andExpect { status { isOk() } }
        form("/scan-lists/undo", "zone" to "").andExpect { status { isOk() } }
        lists().map { it.first } shouldContainExactly listOf("VT Sampleton", "NH Testville")
    }

    @Test
    fun `the owner gets the panel's inputs, and a viewer of a shared recipe sees it read-only and cannot change it`() {
        val owned = mockMvc.get("/recipes/$recipe/codeplug/edit/scan-lists") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        owned shouldContain "aria-label=\"name of scan list NH Testville\""
        owned shouldContain "Add scan list"

        mockMvc.put("/api/recipes/$recipe/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        mockMvc.put("/api/sources/$source/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        val shared = mockMvc.get("/recipes/$recipe/codeplug/edit/scan-lists") { with(bob) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        shared shouldContain "NH Testville"
        shared shouldNotContain "aria-label=\"name of scan list"
        shared shouldNotContain "Add scan list"

        form("/scan-lists/scan-nh-testville/name", "name" to "Bob's", "zone" to "", who = bob).andExpect { status { isNotFound() } }
        form("/channels/$ridge/scan-list", "from" to "scan-nh-testville", "to" to "", "zone" to "", who = bob).andExpect { status { isNotFound() } }
        putLayout("""{"scanLists": []}""", who = bob).andExpect { status { isNotFound() } }
        mockMvc.delete("/api/recipes/$recipe/codeplug/edits/scan-lists") { with(bob); with(csrf()) }.andExpect { status { isNotFound() } }
        edits()["scanLists"].isNull shouldBe true
        lists().map { it.first } shouldNotContain "Bob's"
    }

    /** A fresh generation's qdmr YAML. */
    private fun qdmrCodeplug(): String {
        val runs = json.readTree(
            mockMvc.post("/api/recipes/$recipe/generations") { with(alice); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        ).toList()
        val runId = runs.single { it["targetPluginId"].asString() == "target-qdmr" && it["deviceProfileId"].asString() == "qdmr-generic" }["id"].asLong()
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
