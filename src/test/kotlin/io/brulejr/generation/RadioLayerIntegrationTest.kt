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

/** Step 10e: each radio's layer of edits, after its fit (ADR-0045). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class RadioLayerIntegrationTest(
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
        "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n"
    private val source = source()
    private val recipe = recipe()
    private val ridge: String = preview("common")["channels"].toList().single { it["name"].asString() == "Ridge" }["id"].asString()

    @Test
    fun `a radio edit shows in that radio's view and files only`() {
        patch(dm32uv, ridge, """{"name": "Ridge DM"}""").andExpect { status { isOk() } }

        names(preview(dm32uv)) shouldContain "Ridge DM"
        names(preview("common")) shouldNotContain "Ridge DM"
        names(preview(gd168)) shouldNotContain "Ridge DM"
        preview(dm32uv)["entries"].toList().map { it["stage"].asString() } shouldContain "edit:$dm32uv"

        val files = generate()
        files.getValue(dm32uv) shouldContain "Ridge DM"
        files.getValue(gd168) shouldNotContain "Ridge DM"
    }

    @Test
    fun `a value past the radio's limits is refused, naming the limit`() {
        val name = errors(patch(dm32uv, ridge, """{"name": "Ridge Top Of The Hill"}"""))
        name["name"].asString() shouldContain "16 characters"
        val list = errors(patch(dm32uv, ridge, """{"scanList": "Hilltop Scan"}"""))
        list["scanList"].asString() shouldContain "11 characters"
        edits(dm32uv)["channels"].isEmpty shouldBe true

        // The common layer takes the long name: each radio's fit shortens it.
        patch("common", ridge, """{"name": "Ridge Top Of The Hill"}""").andExpect { status { isOk() } }

        // A radio's added channels have ids of their own.
        val added = mockMvc.post("/api/recipes/$recipe/codeplug/edits/channels") {
            with(alice); with(csrf()); param("layer", dm32uv)
            contentType = MediaType.APPLICATION_JSON
            content = """{"kind": "fm", "name": "Calling", "rxMhz": "146.52"}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        json.readTree(added)["id"].asString() shouldBe "hand-r1"
        names(preview(dm32uv)) shouldContain "Calling"
        names(preview(gd168)) shouldNotContain "Calling"
    }

    @Test
    fun `removing a target deletes its layer, and a viewer cannot change a radio layer`() {
        patch(dm32uv, ridge, """{"name": "Ridge DM"}""").andExpect { status { isOk() } }
        mockMvc.put("/api/recipes/$recipe/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        mockMvc.put("/api/sources/$source/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        json.readTree(
            mockMvc.get("/api/recipes/$recipe/codeplug/edits") { with(bob); param("layer", dm32uv) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
        )["channels"][ridge]["name"].asString() shouldBe "Ridge DM"
        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/$ridge") {
            with(bob); with(csrf()); param("layer", dm32uv)
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Bob's"}"""
        }.andExpect { status { isNotFound() } }

        targets(gd168)
        mockMvc.get("/api/recipes/$recipe/codeplug/edits") { with(alice); param("layer", dm32uv) }.andExpect { status { isNotFound() } }
        targets(dm32uv, gd168)
        edits(dm32uv)["channels"].isEmpty shouldBe true
        names(preview(dm32uv)) shouldContain "Ridge"
    }

    private fun targets(vararg targets: String) {
        mockMvc.put("/api/recipes/$recipe") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Radio layers $tag", "targets": [${targets.joinToString { "\"$it\"" }}], "sourceIds": [$source]}"""
        }.andExpect { status { isOk() } }
    }

    private fun patch(layer: String, channelId: String, body: String): ResultActionsDsl =
        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/$channelId") {
            with(alice); with(csrf()); param("layer", layer)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun errors(result: ResultActionsDsl): JsonNode =
        json.readTree(result.andExpect { status { isBadRequest() } }.andReturn().response.contentAsString)["errors"]

    private fun edits(layer: String): JsonNode =
        json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug/edits") { with(alice); param("layer", layer) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    private fun preview(view: String): JsonNode =
        json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", view) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    private fun names(preview: JsonNode): List<String> = preview["channels"].toList().map { it["name"].asString() }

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
            content = """{"name": "Radio layers $tag", "targets": ["$dm32uv", "$gd168"], "sourceIds": [$source]}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
    )["id"].asLong()

    /** A fresh generation of every target: all of each one's files as text, by target. */
    private fun generate(): Map<String, String> {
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
            val text = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                generateSequence { zip.nextEntry }.filterNot { it.name.startsWith("report.") }.joinToString("\n") { zip.readAllBytes().toString(Charsets.UTF_8) }
            }
            "${run["targetPluginId"].asString()}/${run["deviceProfileId"].asString()}" to text
        }
    }
}
