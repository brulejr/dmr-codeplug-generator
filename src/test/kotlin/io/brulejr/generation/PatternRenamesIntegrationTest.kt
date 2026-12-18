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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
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

/** Step 14a: zone and channel rules in a recipe's chain, checked when saved, in its views, files and edits (ADR-0049). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class PatternRenamesIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice: OidcLoginRequestPostProcessor = TestLogins.operator("alice-$tag").also { login ->
        mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
    }
    private val qdmr = "target-qdmr/qdmr-generic"
    private val dm32uv = "target-dm32uv-cps/dm32uv"
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n" +
        "repeater,Peak,N2CALL,147.3000,147.9000,FM,,100.0,100.0,Testville,NH,US,,\n"
    private val zoneRules = "^NH (.*) => $1 Hills\n# a comment\nNowhere => Here"
    private val channelRules = "FM ^Testville :: ^Ridge$ => Ridge Top\nDMR :: (.*) => $1 D"
    private val recipe = recipe()

    /** The recipe with Zones, Channels and Scan lists, the first two with rules. */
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
                content = """{"name": "Renames $tag", "targets": ["$qdmr", "$dm32uv"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        putTransforms(id, chain(zoneRules, channelRules)).andExpect { status { isOk() } }
        return id
    }

    private fun chain(zones: String, channels: String): String = json.writeValueAsString(
        listOf(
            mapOf("pluginId" to "transform-zones", "params" to mapOf("rules" to zones)),
            mapOf("pluginId" to "transform-names", "params" to mapOf("template" to "{tg}", "rules" to channels)),
            mapOf("pluginId" to "transform-scan-lists"),
        ),
    )

    private fun putTransforms(id: Long, body: String): ResultActionsDsl = mockMvc.put("/api/recipes/$id/transforms") {
        with(alice); with(csrf())
        contentType = MediaType.APPLICATION_JSON
        content = body
    }

    private fun preview(view: String = "common"): JsonNode = json.readTree(
        mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", view) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
    )

    private fun names(node: JsonNode, list: String): List<String> = node[list].toList().map { it["name"].asString() }

    private fun channelId(node: JsonNode, name: String): String = node["channels"].toList().single { it["name"].asString() == name }["id"].asString()

    @Test
    fun `the rules rename zones and channels, zones keeping their ids, and are reported`() {
        val common = preview()
        names(common, "zones") shouldContainExactly listOf("VT Sampleton", "Testville Hills")
        common["zones"].toList().map { it["id"].asString() } shouldContain "zone-nh-testville"
        names(common, "scanLists") shouldContain "Testville Hills"
        val channels = names(common, "channels")
        channels shouldContain "Ridge Top"
        channels shouldContain "Peak"
        channels.single { it != "Ridge Top" && it != "Peak" } shouldEndWith " D"

        val entries = common["entries"].toList().map { "${it["code"].asString()} ${it["subject"].asString()}" }
        entries shouldContain "RENAME_RULE line 1: ^NH (.*) => \$1 Hills"
        entries shouldContain "RENAME_UNUSED line 3: Nowhere => Here"
        entries shouldContain "RENAME_RULE line 2: DMR :: (.*) => \$1 D"
    }

    @Test
    fun `two zones renamed alike stay two zones, and the radio's fit tells them apart`() {
        putTransforms(recipe, chain("^.*$ => Area", "")).andExpect { status { isOk() } }
        val common = preview()
        names(common, "zones") shouldContainExactly listOf("Area", "Area")
        common["zones"].toList().map { it["id"].asString() }.toSet().size shouldBe 2
        common["entries"].toList().map { it["code"].asString() } shouldContain "RENAME_ZONE_CLASH"

        val radio = names(preview(dm32uv), "zones")
        radio.size shouldBe 2
        radio.toSet().size shouldBe 2
    }

    @Test
    fun `a generation writes the renamed zones and channels`() {
        val yaml = qdmrCodeplug()
        yaml shouldContain "name: \"Testville Hills\""
        yaml shouldContain "name: \"Ridge Top\""
    }

    @Test
    fun `bad rules are refused when saving, naming the line, and nothing is saved`() {
        val refused = putTransforms(recipe, chain("Mount => Mt\n(broken => x", "Peak => $2")).andExpect { status { isBadRequest() } }
            .andReturn().response.contentAsString
        val errors = json.readTree(refused)["errors"]
        errors["transforms[0].params.rules"].asString() shouldContain "line 2: the pattern does not compile"
        errors["transforms[1].params.rules"].asString() shouldContain "line 1: the replacement refers to a group"
        transforms().map { it["params"]["rules"]?.asString() } shouldContainExactly listOf(zoneRules, channelRules, null)

        // The step's form refuses the same way, with the error by the field.
        val html = mockMvc.post("/recipes/$recipe/transforms/1") {
            with(alice); with(csrf())
            header("HX-Request", "true")
            param("param.template", "{tg}")
            param("param.rules", "ok => fine\r\nFM (x :: a => b")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        html shouldContain "is-invalid"
        html shouldContain "Channel rules line 2: the zone pattern does not compile"
        transforms()[1]["params"]["rules"].asString() shouldBe channelRules
    }

    @Test
    fun `the rules are edited in a block of lines and counted in the step's row`() {
        val row = mockMvc.get("/recipes/$recipe/transforms") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        row shouldContain "Zone rules: 3 lines"
        row shouldContain "Channel rules: 2 lines"

        val form = mockMvc.get("/recipes/$recipe/transforms/0") { with(alice); header("HX-Request", "true") }
            .andExpect { status { isOk() } }.andReturn().response.contentAsString
        val textarea = Regex("<textarea[^>]*name=\"param.rules\"[^>]*>([^<]*)</textarea>").find(form)!!
        textarea.value shouldContain "rows=\"6\""
        textarea.value shouldContain "data-saved=\""
        textarea.groupValues[1] shouldContain "# a comment\nNowhere =&gt; Here"

        mockMvc.get("/api/plugins/transform-zones") { with(alice) }.andExpect {
            status { isOk() }
            jsonPath("$.parameters[?(@.key == 'rules')].type.lines") { value(6) }
        }
    }

    @Test
    fun `hand edits of a renamed channel and a renamed zone still apply`() {
        val ridge = channelId(preview(), "Ridge Top")
        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/$ridge") {
            with(alice); with(csrf()); param("layer", "common")
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Ridge Hand"}"""
        }.andExpect { status { isOk() } }
        names(preview(), "channels") shouldContain "Ridge Hand"

        val radio = preview(dm32uv)
        val zone = radio["zones"].toList().single { it["name"].asString() == "Testville Hills" }["id"].asString()
        mockMvc.put("/api/recipes/$recipe/codeplug/edits/settings/zones/$zone") {
            with(alice); with(csrf()); param("layer", dm32uv)
            contentType = MediaType.APPLICATION_JSON
            content = """{"rxOnly": "true"}"""
        }.andExpect { status { isOk() } }
        preview(dm32uv)["channels"].toList().single { it["id"].asString() == ridge }["settings"]["RX only"].asString() shouldBe "on"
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
