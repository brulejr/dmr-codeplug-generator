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
import io.kotest.matchers.collections.shouldBeEmpty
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
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 6c: a private source shared read-only with named users (ADR-0035, ADR-0038). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class SourceShareIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice = login("alice-$tag")
    private val bob = login("bob-$tag")
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n"

    /** Alice's two imports report the same repeater; only the first is shared, the second wins her merge. */
    private val shared = source(alice, "Shared $tag", 0, "Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sharedton $tag,VT,US,BrandMeister,TS1:91")
    private val kept = source(alice, "Kept $tag", 10, "Hill,N0CALL,442.1125,447.1125,DMR,1,,,Secretville $tag,VT,US,BrandMeister,TS2:3100")

    @Test
    fun `nothing of a private source shows to another user until it is shared, and nothing after it is taken back`() {
        val repeater = aliceRepeater()
        sourceNames(bob).contains("Shared $tag") shouldBe false
        mockMvc.get("/api/sources/$shared") { with(bob) }.andExpect { status { isNotFound() } }
        poolRows(bob).shouldBeEmpty()
        mockMvc.get("/api/pool/repeaters/$repeater") { with(bob) }.andExpect { status { isNotFound() } }

        share(shared, "user-bob-$tag").andExpect { status { isOk() } }.andReturn().response.contentAsString shouldContain "user-bob-$tag"
        val listing = listings(bob).single { it["source"]["id"].asLong() == shared }
        listing["sharedBy"].asString() shouldBe "user-alice-$tag"
        sourceNames(bob).contains("Kept $tag") shouldBe false
        poolRows(bob).map { it["id"].asLong() } shouldContainExactly listOf(repeater)
        mockMvc.get("/sources") { with(bob) }.andReturn().response.contentAsString shouldContain "shared by user-alice-$tag"

        mockMvc.delete("/api/sources/$shared/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        sourceNames(bob).contains("Shared $tag") shouldBe false
        poolRows(bob).shouldBeEmpty()
        mockMvc.get("/api/pool/repeaters/$repeater") { with(bob) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `the user sees the shared source's own values, never the owner's other imports, edits or hidden records`() {
        val repeater = aliceRepeater()
        detail(alice, repeater)["fields"]["city"].asString() shouldBe "Secretville $tag"
        mockMvc.patch("/api/pool/repeaters/$repeater") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Alice's own name"}"""
        }.andExpect { status { isOk() } }
        mockMvc.put("/api/pool/repeaters/$repeater/hidden") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"hidden": true}"""
        }.andExpect { status { isOk() } }
        share(shared, "user-bob-$tag").andExpect { status { isOk() } }

        val row = poolRows(bob).single()
        row["city"].asString() shouldBe "Sharedton $tag"
        row["name"].asString() shouldBe "Hill"
        row["sourceNames"].toList().map { it.asString() } shouldContainExactly listOf("Shared $tag")
        val seen = detail(bob, repeater)
        seen["fields"]["city"].asString() shouldBe "Sharedton $tag"
        seen["provenance"].toList().map { it["sourceName"].asString() } shouldContainExactly listOf("Shared $tag")
        seen["plan"].toList().map { it["number"].asInt() } shouldContainExactly listOf(91)
        mockMvc.get("/api/pool/repeaters/$repeater") { with(bob) }.andReturn().response.contentAsString shouldNotContain "Secretville"

        // Bob's own edit lays over what the source gave him, and stays his.
        mockMvc.patch("/api/pool/repeaters/$repeater") {
            with(bob); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Bob's name"}"""
        }.andExpect { status { isOk() } }
        poolRows(bob).single()["name"].asString() shouldBe "Bob's name"
        detail(alice, repeater)["fields"]["name"].asString() shouldBe "Alice's own name"
    }

    @Test
    fun `the user can select the shared source in a recipe, but cannot change, run, upload to, delete or share it`() {
        share(shared, "user-bob-$tag").andExpect { status { isOk() } }

        mockMvc.put("/api/sources/$shared/params") {
            with(bob); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = "{}"
        }.andExpect { status { isForbidden() } }
        mockMvc.post("/api/sources/$shared/runs") { with(bob); with(csrf()) }.andExpect { status { isForbidden() } }
        upload(bob, shared, "Hill,N0CALL,442.1125,447.1125,DMR,1,,,Elsewhere,VT,US,BrandMeister,TS1:91").andExpect { status { isForbidden() } }
        mockMvc.delete("/api/sources/$shared") { with(bob); with(csrf()) }.andExpect { status { isForbidden() } }
        mockMvc.put("/api/sources/$shared/shares/user-alice-$tag") { with(bob); with(csrf()) }.andExpect { status { isForbidden() } }
        mockMvc.get("/api/sources/$shared/shares") { with(bob) }.andExpect { status { isForbidden() } }
        val page = mockMvc.get("/sources/$shared") { with(bob) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "shared by user-alice-$tag"
        page shouldNotContain "Share with"

        val recipe = json.readTree(
            mockMvc.post("/api/recipes") {
                with(bob); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Shared $tag", "targets": ["target-qdmr/qdmr-generic"], "sourceIds": [$shared]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        val codeplug = json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug") { with(bob) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)
        codeplug["counts"]["repeaters"].asInt() shouldBe 1
        mockMvc.get("/api/recipes/$recipe/codeplug") { with(bob) }.andReturn().response.contentAsString shouldNotContain "Secretville"
    }

    @Test
    fun `sharing names someone who has logged in, other than the owner`() {
        share(shared, "nobody-$tag").andExpect { status { isBadRequest() } }
        share(shared, "user-alice-$tag").andExpect { status { isBadRequest() } }
        share(shared, "USER-BOB-$tag").andExpect { status { isOk() } }
        mockMvc.get("/api/sources/$shared/shares") { with(alice) }.andReturn().response.contentAsString shouldBe """["user-bob-$tag"]"""

        val page = mockMvc.post("/sources/$shared/shares") {
            with(alice); with(csrf())
            header("HX-Request", "true")
            param("username", "nobody-$tag")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "No one called nobody-$tag has logged in yet."
        page shouldContain "user-bob-$tag"
    }

    private fun login(name: String): OidcLoginRequestPostProcessor =
        TestLogins.operator(name).also { mockMvc.get("/api/account/me") { with(it) } }

    private fun source(login: OidcLoginRequestPostProcessor, name: String, priority: Int, row: String): Long {
        val id = json.readTree(
            mockMvc.post("/api/sources") {
                with(login); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "$name", "pluginId": "source-csv-import", "priority": $priority}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        upload(login, id, row).andExpect { status { isCreated() } }
        return id
    }

    private fun upload(login: OidcLoginRequestPostProcessor, source: Long, row: String) =
        mockMvc.multipart("/api/sources/$source/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", (header + "repeater,$row\n").toByteArray()))
            with(login); with(csrf())
        }

    private fun share(source: Long, username: String) =
        mockMvc.put("/api/sources/$source/shares/$username") { with(alice); with(csrf()) }

    private fun listings(login: OidcLoginRequestPostProcessor): List<JsonNode> =
        json.readTree(mockMvc.get("/api/sources") { with(login) }.andReturn().response.contentAsString).toList()

    private fun sourceNames(login: OidcLoginRequestPostProcessor) = listings(login).map { it["source"]["name"].asString() }

    private fun poolRows(login: OidcLoginRequestPostProcessor): List<JsonNode> =
        json.readTree(mockMvc.get("/api/pool/repeaters") { with(login); param("q", tag) }.andReturn().response.contentAsString)["rows"].toList()

    private fun detail(login: OidcLoginRequestPostProcessor, id: Long): JsonNode =
        json.readTree(mockMvc.get("/api/pool/repeaters/$id") { with(login) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    /** Alice's one repeater, which both her imports report. */
    private fun aliceRepeater(): Long = poolRows(alice).single()["id"].asLong()
}
