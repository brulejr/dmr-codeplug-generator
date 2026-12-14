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
import io.kotest.matchers.collections.shouldContainExactly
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
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 1b over HTTP: CSV sources, uploads and their runs, and the pool they fill. Made-up callsigns only. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class IngestIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,city,country,network,talkgroups\n"

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}")

    private fun create(login: OidcLoginRequestPostProcessor, name: String = "Mine ${UUID.randomUUID()}"): Long {
        val body = mockMvc.post("/api/sources") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "$name", "pluginId": "source-csv-import"}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        return json.readTree(body)["id"].asLong()
    }

    private fun upload(login: OidcLoginRequestPostProcessor, sourceId: Long, csv: String): JsonNode {
        val body = mockMvc.multipart("/api/sources/$sourceId/uploads") {
            file(MockMultipartFile("file", "repeaters.csv", "text/csv", csv.toByteArray()))
            with(login)
            with(csrf())
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        return json.readTree(body)
    }

    private fun poolCallsigns(login: OidcLoginRequestPostProcessor, q: String): List<String> {
        val body = mockMvc.get("/api/pool/repeaters") { with(login); param("q", q) }.andReturn().response.contentAsString
        return json.readTree(body)["rows"].toList().map { it["callsign"].asString() }
    }

    @Test
    fun `an upload fills the pool, with each bad row a warning on its line`() {
        val alice = user()
        val id = create(alice)
        val tag = UUID.randomUUID().toString().take(8)
        val run = upload(
            alice, id,
            header +
                "repeater,Hill $tag,N0CALL,442.100,447.100,DMR,1,Testville,US,BrandMeister,TS1:91;TS2:3100\n" +
                "repeater,Valley $tag,N1CALL,146.940,146.340,FM,,Testville,US,,\n" +
                "repeater,Broken $tag,N2CALL,442.2,447.2,DMR,,,,,\n" +
                "simplex,Calling $tag,,146.520,,FM,,,,,\n" +
                "repeater,Lake $tag,N3CALL,443.1,448.1,DMR,2,,,,\n",
        )

        run["status"].asString() shouldBe "SUCCEEDED"
        run["counts"]["repeaters"].asInt() shouldBe 3
        run["counts"]["simplex"].asInt() shouldBe 1
        run["warnings"].toList().map { it["line"].asInt() } shouldContainExactly listOf(4)
        run["warnings"][0]["message"].asString() shouldContain "color_code is required"
        poolCallsigns(alice, tag).sorted() shouldContainExactly listOf("N0CALL", "N1CALL", "N3CALL")
    }

    @Test
    fun `too many bad rows fail the run and leave the pool as it was`() {
        val alice = user()
        val id = create(alice)
        val tag = UUID.randomUUID().toString().take(8)
        upload(alice, id, header + "repeater,Hill $tag,N0CALL,442.100,447.100,DMR,1,,,,\n")

        val run = upload(alice, id, header + "repeater,Other $tag,N1CALL,442.3,447.3,DMR,1,,,,\ntower,X,,,,,,,,,\n")

        run["status"].asString() shouldBe "FAILED"
        run["error"].asString() shouldBe "1 of 2 rows are bad, more than 20%; nothing was imported"
        poolCallsigns(alice, tag) shouldContainExactly listOf("N0CALL")
    }

    @Test
    fun `another user can neither see a private source nor its rows`() {
        val (alice, bob) = user() to user()
        val id = create(alice)
        val tag = UUID.randomUUID().toString().take(8)
        upload(alice, id, header + "repeater,Hill $tag,N0CALL,442.100,447.100,DMR,1,,,,\n")

        mockMvc.get("/api/sources/$id") { with(bob) }.andExpect { status { isNotFound() } }
        mockMvc.multipart("/api/sources/$id/uploads") {
            file(MockMultipartFile("file", "x.csv", "text/csv", "kind\n".toByteArray()))
            with(bob)
            with(csrf())
        }.andExpect { status { isNotFound() } }
        poolCallsigns(bob, tag).isEmpty() shouldBe true
        mockMvc.get("/pool") { with(bob); param("q", tag) }.andReturn().response.contentAsString shouldNotContain "Hill $tag"
    }

    @Test
    fun `a new source needs a name of its own`() {
        val alice = user()
        create(alice, "Twice")
        mockMvc.post("/api/sources") {
            with(alice)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "twice", "pluginId": "source-csv-import"}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.errors.name") { value("is already used by another of your sources") }
        }
    }

    @Test
    fun `deleting a source removes the rows only it reported`() {
        val alice = user()
        val id = create(alice)
        val tag = UUID.randomUUID().toString().take(8)
        upload(alice, id, header + "repeater,Hill $tag,N0CALL,442.100,447.100,DMR,1,,,,\n")

        mockMvc.delete("/api/sources/$id") { with(alice); with(csrf()) }.andExpect { status { isNoContent() } }

        poolCallsigns(alice, tag).isEmpty() shouldBe true
        mockMvc.get("/api/sources/$id") { with(alice) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `the pages render, and htmx gets fragments and redirects`() {
        val alice = user()
        mockMvc.post("/sources") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("name", "Page source")
            param("pluginId", "source-csv-import")
        }.andExpect { status { isOk() }; header { string("HX-Redirect", org.hamcrest.Matchers.startsWith("/sources/")) } }
        val id = json.readTree(mockMvc.get("/api/sources") { with(alice) }.andReturn().response.contentAsString)[0]["source"]["id"].asLong()
        val tag = UUID.randomUUID().toString().take(8)

        val runs = mockMvc.multipart("/sources/$id/uploads") {
            file(MockMultipartFile("file", "page.csv", "text/csv", (header + "repeater,Hill $tag,N0CALL,442.100,447.100,DMR,1,,,,\n").toByteArray()))
            with(alice)
            with(csrf())
            header("HX-Request", "true")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        runs shouldContain "id=\"runs\""
        runs shouldContain "succeeded"

        mockMvc.get("/sources") { with(alice) }.andReturn().response.contentAsString shouldContain "Page source"
        mockMvc.get("/sources/$id") { with(alice) }.andReturn().response.contentAsString shouldContain "page.csv"
        val results = mockMvc.get("/pool/results") { with(alice); param("q", tag) }.andReturn().response.contentAsString
        results shouldContain "Hill $tag"
        val repeaterId = Regex("/pool/repeaters/(\\d+)").find(results)!!.groupValues[1]
        mockMvc.get("/pool/repeaters/$repeaterId") { with(alice) }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("442.100 MHz")) }
        }
    }

    @Test
    fun `health and info include sources and the pool`() {
        mockMvc.get("/actuator/health") { with(TestLogins.operator()) }.andExpect {
            jsonPath("$.components.ingest.status") { value("UP") }
            jsonPath("$.components.catalog.status") { value("UP") }
            jsonPath("$.components.csvImport.status") { value("UP") }
        }
        mockMvc.get("/actuator/info") { with(TestLogins.operator()) }.andExpect {
            jsonPath("$.ingest.uploadPlugins") { value(org.hamcrest.Matchers.containsInAnyOrder("source-csv-import", "source-cpeditor-import", "source-qdmr-import", "source-anytone-import", "source-chirp-import")) }
            jsonPath("$.catalog.retireAfterRuns") { value(3) }
        }
    }
}
