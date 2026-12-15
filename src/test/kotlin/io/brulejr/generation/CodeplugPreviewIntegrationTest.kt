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
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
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
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/** Step 4e: the recipe page's codeplug before the fit to a device (ADR-0032). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CodeplugPreviewIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n"

    /** A made-up operator; with [profile], their callsign and DMR ID are set. */
    private fun user(profile: Boolean = true): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}").also { login ->
        if (profile) {
            mockMvc.post("/profile") {
                with(login)
                with(csrf())
                param("callsign", "N0CALL")
                param("dmrId", "1234567")
            }
        } else {
            mockMvc.get("/profile") { with(login) }
        }
    }

    /** A recipe for [target] over made-up repeaters; with [keepDefaults] false its transform chain is emptied. */
    private fun recipe(
        login: OidcLoginRequestPostProcessor,
        rows: String,
        target: String = "target-qdmr/qdmr-generic",
        keepDefaults: Boolean = true,
    ): Long {
        val source = json.readTree(
            mockMvc.post("/api/sources") {
                with(login)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up ${UUID.randomUUID()}", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.multipart("/api/sources/$source/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", (header + rows).toByteArray()))
            with(login)
            with(csrf())
        }.andExpect { status { isCreated() } }
        val id = json.readTree(
            mockMvc.post("/api/recipes") {
                with(login)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Preview ${UUID.randomUUID()}", "targets": ["$target"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        if (!keepDefaults) putTransforms(login, id, "[]")
        return id
    }

    private fun putTransforms(login: OidcLoginRequestPostProcessor, recipeId: Long, body: String) =
        mockMvc.put("/api/recipes/$recipeId/transforms") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect { status { isOk() } }

    private fun preview(login: OidcLoginRequestPostProcessor, recipeId: Long, view: String? = null): JsonNode =
        json.readTree(
            mockMvc.get("/api/recipes/$recipeId/codeplug") {
                with(login)
                if (view != null) param("view", view)
            }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
        )

    /** A fresh generation's report and qdmr YAML. */
    private fun generate(login: OidcLoginRequestPostProcessor, recipeId: Long): Pair<JsonNode, String> = generate(login, recipeId, "codeplug.yaml")

    /** A fresh generation's report and its file [file]. */
    private fun generate(login: OidcLoginRequestPostProcessor, recipeId: Long, file: String): Pair<JsonNode, String> {
        val runId = json.readTree(
            mockMvc.post("/api/recipes/$recipeId/generations") { with(login); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        )[0]["id"].asLong()
        repeat(100) {
            val run = json.readTree(mockMvc.get("/api/generations/$runId") { with(login) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) {
                run["status"].asString() shouldBe "SUCCEEDED"
                val report = json.readTree(mockMvc.get("/api/generations/$runId/report") { with(login) }.andReturn().response.contentAsString)
                val bytes = mockMvc.get("/api/generations/$runId/artifact") { with(login) }.andReturn().response.contentAsByteArray
                val yaml = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                    generateSequence { zip.nextEntry }.first { it.name == file }.let { zip.readAllBytes().toString(Charsets.UTF_8) }
                }
                return report to yaml
            }
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }

    private fun names(yaml: String, from: String, to: String): List<String> =
        Regex("name: \"([^\"]*)\"").findAll(yaml.substringAfter("\n$from:").substringBefore("\n$to:")).map { it.groupValues[1] }.toList()

    private val twoSites =
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:91;TS2:3100\n" +
            "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n"

    @Test
    fun `the preview matches a generation's codeplug for a profile without limits`() {
        val alice = user()
        val id = recipe(alice, twoSites)

        val preview = preview(alice, id)
        val (_, yaml) = generate(alice, id)

        val channelNames: List<String> = preview["channels"].toList().map { it["name"].asString() }
        val zoneNames: List<String> = preview["zones"].toList().map { it["name"].asString() }
        channelNames shouldContainExactly names(yaml, "channels", "zones")
        zoneNames shouldContainExactly names(yaml, "zones", "scanLists")
        preview["counts"]["channels"].asInt() shouldBe 3
        preview["counts"]["repeaters"].asInt() shouldBe 2
        val fm = preview["channels"].toList().first { it["mode"].asString() == "FM" }
        fm["rxMhz"].asString() shouldBe "146.640"
        fm["txTone"].asString() shouldBe "100.0"
        val dmr = preview["channels"].toList().first { it["mode"].asString() == "DMR" }
        dmr["talkgroup"].isNull shouldBe false
        dmr["timeslot"].asInt() shouldBe 1
        // The placeholder radio settings stay out of it.
        preview.has("settings") shouldBe false
        preview.toString() shouldNotContain "PREVIEW"
    }

    @Test
    fun `names stay whole and zones are not split where a radio's profile would fit them`() {
        val alice = user()
        // 33 repeaters with two talkgroups each: 66 channels in the one zone of an empty chain, past the DM-32UV's 64.
        val rows = (1..33).joinToString("") { n ->
            "repeater,Sampleton Mountain ${"%02d".format(n)},N0CALL,442.${"%03d".format(n * 25)},447.${"%03d".format(n * 25)},DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:91;TS2:3100\n"
        }
        val id = recipe(alice, rows, target = "target-qdmr/dm32uv", keepDefaults = false)

        val preview = preview(alice, id)
        preview["zones"] shouldHaveSize 1
        preview["zones"][0]["channelIds"] shouldHaveSize 66
        preview["channels"].toList().maxOf { it["name"].asString().length } shouldBeGreaterThan 16

        val (report, yaml) = generate(alice, id)
        report["counts"]["zones"].asInt() shouldBeGreaterThan 1
        names(yaml, "channels", "zones").maxOf { it.length } shouldBe 16
    }

    @Test
    fun `the card renders for an operator without a callsign, and not for another user's recipe`() {
        val bob = user(profile = false)
        val id = recipe(bob, twoSites)

        mockMvc.get("/recipes/$id") { with(bob) }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("id=\"codeplug-preview\"")) }
            content { string(org.hamcrest.Matchers.containsString("hx-get=\"/recipes/$id/codeplug\"")) }
        }
        val card = mockMvc.get("/recipes/$id/codeplug") {
            with(bob)
            header("HX-Request", "true")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        card shouldContain "Zones"
        card shouldContain "146.640"
        card shouldContain "VT Sampleton"
        card shouldNotContain "PREVIEW"

        val eve = user()
        mockMvc.get("/recipes/$id/codeplug") { with(eve) }.andExpect { status { isNotFound() } }
        mockMvc.get("/api/recipes/$id/codeplug") { with(eve) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `a Transforms card change asks the card to reload, and the preview follows the chain`() {
        val alice = user()
        val id = recipe(alice, twoSites, keepDefaults = false)
        preview(alice, id)["channels"].toList().map { it["name"].asString() } shouldContainExactlyInAnyOrder listOf("Hill TG 91", "Hill TG 3100", "Ridge")

        val added = mockMvc.post("/recipes/$id/transforms") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("op", "add")
            param("addTransform", "transform-names")
        }.andExpect { status { isOk() } }.andReturn().response
        added.getHeader("HX-Trigger") shouldBe """{"recipe-chain-changed": {"target": "#codeplug-preview"}}"""

        val saved = mockMvc.post("/recipes/$id/transforms/0") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("param.template", "{callsign} {tgnum}")
        }.andExpect { status { isOk() } }.andReturn().response
        saved.getHeader("HX-Trigger") shouldNotBe null
        preview(alice, id)["channels"].toList().map { it["name"].asString() }.filter { it.startsWith("N0CALL") } shouldContainExactlyInAnyOrder listOf("N0CALL 91", "N0CALL 3100")

        // A refused change leaves the chain, and so the card, as it was.
        val refused = mockMvc.post("/recipes/$id/transforms/0") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("param.template", "{town}")
        }.andExpect { status { isOk() } }.andReturn().response
        refused.getHeader("HX-Trigger") shouldBe null
    }

    // Two DMR sites with the same talkgroup, so the default chain names both channels alike (issue #50).
    private val twoParrots =
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
            "repeater,Ridge,N1CALL,443.1125,448.1125,DMR,1,,,Testville,NH,US,BrandMeister,TS1:9990\n"

    @Test
    fun `the raw view is the codeplug as expanded, before the transforms`() {
        val alice = user()
        val id = recipe(alice, twoSites)

        val raw = preview(alice, id, "raw")
        val common = preview(alice, id)
        raw["view"].asString() shouldBe "raw"
        common["view"].asString() shouldBe "common"
        // Expansion names channels <repeater> <talkgroup> in one zone; the default chain renames and zones them by site.
        raw["channels"].toList().map { it["name"].asString() } shouldContainExactlyInAnyOrder listOf("Hill TG 91", "Hill TG 3100", "Ridge")
        raw["zones"] shouldHaveSize 1
        common["zones"] shouldHaveSize 2
        raw["entries"].toList().none { it["stage"].asString().startsWith("transform:") } shouldBe true
    }

    @Test
    fun `a radio's view is what its generation writes, with repeated names told apart by zone`() {
        val alice = user()
        val id = recipe(alice, twoParrots, target = "target-dm32uv-cps/dm32uv")

        preview(alice, id)["channels"].toList().map { it["name"].asString() } shouldContainExactly listOf("TG 9990", "TG 9990")
        val radio = preview(alice, id, "target-dm32uv-cps/dm32uv")
        val names = radio["channels"].toList().map { it["name"].asString() }
        names[0] shouldBe "TG 9990"
        names[1] shouldStartWith "TG 9990 "
        names.forEach { it shouldNotContain "~" }
        radio["entries"].toList().map { it["code"].asString() } shouldContain "CPS_NAME"

        val (_, channels) = generate(alice, id, "channels.csv")
        val written = channels.lines().drop(1).filter { it.isNotBlank() }.map { it.split(',')[1].trim('"') }
        written shouldContainExactly names
    }

    @Test
    fun `the card offers raw, common and each radio, keeps the chosen one, and refuses a view the recipe has not`() {
        val alice = user()
        val id = recipe(alice, twoParrots, target = "target-dm32uv-cps/dm32uv")

        val card = mockMvc.get("/recipes/$id/codeplug") {
            with(alice)
            header("HX-Request", "true")
            param("view", "target-dm32uv-cps/dm32uv")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        card shouldContain "id=\"codeplug-view\""
        card shouldContain "<option value=\"raw\""
        card shouldContain "<option value=\"common\""
        card shouldContain "<option value=\"target-dm32uv-cps/dm32uv\" selected"
        card shouldContain "as this radio gets it"

        // Every view opens collapsed, the raw view's single zone too.
        listOf("raw", "common", "target-dm32uv-cps/dm32uv").forEach { view ->
            val html = mockMvc.get("/recipes/$id/codeplug") { with(alice); header("HX-Request", "true"); param("view", view) }
                .andExpect { status { isOk() } }.andReturn().response.contentAsString
            html shouldContain "<details"
            Regex("<details[^>]*\\sopen").containsMatchIn(html) shouldBe false
        }

        mockMvc.get("/recipes/$id") { with(alice) }.andExpect {
            content { string(org.hamcrest.Matchers.containsString("hx-include=\"#codeplug-view\"")) }
        }
        mockMvc.get("/recipes/$id/codeplug") { with(alice); param("view", "target-qdmr/dm32uv") }.andExpect { status { isNotFound() } }
        mockMvc.get("/api/recipes/$id/codeplug") { with(alice); param("view", "target-qdmr/dm32uv") }.andExpect { status { isNotFound() } }
    }
}
