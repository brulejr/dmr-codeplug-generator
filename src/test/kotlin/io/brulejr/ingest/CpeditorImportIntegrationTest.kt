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

package io.brulejr.ingest

import io.brulejr.TestcontainersConfiguration
import io.brulejr.security.TestLogins
import io.kotest.matchers.collections.shouldHaveSize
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
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.File
import java.util.UUID

/** Step 1d over HTTP: CPEditor files through the plugin into the pool, and source settings forms. Made-up data only. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CpeditorImportIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val fixtures = File("plugins/source-cpeditor-import/src/test/resources")

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("cpe-${UUID.randomUUID()}")

    private fun create(login: OidcLoginRequestPostProcessor, params: String): Long {
        val body = mockMvc.post("/api/sources") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Codeplug ${UUID.randomUUID()}", "pluginId": "source-cpeditor-import", "params": $params}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        return json.readTree(body)["id"].asLong()
    }

    private fun upload(login: OidcLoginRequestPostProcessor, id: Long, file: String): JsonNode {
        val body = mockMvc.multipart("/api/sources/$id/uploads") {
            file(MockMultipartFile("file", file, null, File(fixtures, file).readBytes()))
            with(login)
            with(csrf())
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        return json.readTree(body)
    }

    /** A user's pool, without the ids and source names that differ between users. */
    private fun pool(login: OidcLoginRequestPostProcessor): Pair<List<String>, List<String>> {
        fun rows(path: String) = json.readTree(mockMvc.get(path) { with(login) }.andReturn().response.contentAsString)["rows"]
            .toList().map { row -> (row as tools.jackson.databind.node.ObjectNode).deepCopy().apply { remove("id"); remove("sourceNames") }.toString() }.sorted()
        val repeaters = rows("/api/pool/repeaters")
        val plans = json.readTree(mockMvc.get("/api/pool/repeaters") { with(login) }.andReturn().response.contentAsString)["rows"]
            .toList().flatMap { r ->
                json.readTree(mockMvc.get("/api/pool/repeaters/${r["id"].asLong()}") { with(login) }.andReturn().response.contentAsString)["plans"]
                    .toList().map { "${r["name"].asString()} TS${it["timeslot"]} ${it["number"]} ${it["name"]}" }
            }.sorted()
        return (repeaters + rows("/api/pool/simplex")) to plans
    }

    @Test
    fun `the JSON and CSV forms of one codeplug import to the same pool rows`() {
        val (alice, bob) = user() to user()
        val fromJson = upload(alice, create(alice, """{"skipZones": "Testing"}"""), "made-up-codeplug.json")
        val fromCsv = upload(bob, create(bob, """{"skipZones": "Testing"}"""), "made-up-codeplug.csv")

        fromJson["status"].asString() shouldBe "SUCCEEDED"
        fromCsv["status"].asString() shouldBe "SUCCEEDED"
        fromJson["counts"]["repeaters"].asInt() shouldBe 5
        fromJson["counts"]["simplex"].asInt() shouldBe 2
        val (aliceRows, alicePlans) = pool(alice)
        val (bobRows, bobPlans) = pool(bob)
        aliceRows shouldBe bobRows
        alicePlans shouldBe bobPlans
        aliceRows.single { "Sampleton UHF DMR" in it } shouldContain "\"callsign\":\"N0CALL\""
        alicePlans shouldHaveSize 7
    }

    @Test
    fun `settings are checked when a source is created or changed`() {
        val alice = user()
        mockMvc.post("/api/sources") {
            with(alice)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Bad ${UUID.randomUUID()}", "pluginId": "source-cpeditor-import", "params": {"network": "${"x".repeat(41)}", "bogus": "1"}}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.errors['params.network']") { value("must be at most 40 characters") }
            jsonPath("$.errors['params.bogus']") { value("is not a parameter of this plugin") }
        }

        val id = create(alice, "{}")
        mockMvc.put("/api/sources/$id/params") {
            with(alice)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"network": "TGIF", "skipZones": "Testing"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.params.network") { value("TGIF") }
        }
        mockMvc.put("/api/sources/$id/params") {
            with(user())
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"network": "Mine"}"""
        }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `the settings forms are rendered from the plugin's parameters and validate`() {
        val alice = user()
        mockMvc.get("/sources/parameter-fields") { with(alice); param("pluginId", "source-cpeditor-import") }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("name=\"param.skipZones\"")) }
            content { string(org.hamcrest.Matchers.containsString("Default: BrandMeister")) }
        }

        val page = mockMvc.post("/sources") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("name", "Form ${UUID.randomUUID()}")
            param("pluginId", "source-cpeditor-import")
            param("param.network", "x".repeat(41))
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "Talkgroup network must be at most 40 characters"

        val id = create(alice, "{}")
        val saved = mockMvc.post("/sources/$id/params") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("param.network", "TGIF")
            param("param.skipZones", "Testing")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        saved shouldContain "Settings saved"
        saved shouldContain "value=\"TGIF\""
        mockMvc.get("/api/sources/$id") { with(alice) }.andExpect { jsonPath("$.params.skipZones") { value("Testing") } }
    }
}
