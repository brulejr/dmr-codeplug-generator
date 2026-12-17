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

package io.brulejr.recipe

import io.brulejr.TestcontainersConfiguration
import io.brulejr.security.TestLogins
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 6d: a recipe shared read-only with named users, who can copy it (ADR-0035, ADR-0039). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, BaseFileTargetConfiguration::class)
class RecipeShareIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice = login("alice-$tag")
    private val bob = login("bob-$tag")
    private val baseTarget = "${BaseFileTarget.ID}/${BaseFileTarget.PROFILE}"
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n"

    /** Alice's two imports, each with its own repeater; only the first is shared with Bob. */
    private val open = source("Open $tag", "Hill,N0CALL,442.1125,447.1125,DMR,1,,,Openton $tag,VT,US,BrandMeister,TS1:91")
    private val private = source("Private $tag", "Ridge,N0CALL,443.5500,448.5500,DMR,1,,,Secretville $tag,VT,US,BrandMeister,TS2:3100")

    /** Alice's recipe selecting both imports, for a made-up radio whose base file she uploaded. */
    private val recipe = aliceRecipe()

    @Test
    fun `nothing of a recipe shows to another user until it is shared, and nothing after it is taken back`() {
        sharedNames(bob).shouldBeEmpty()
        mockMvc.get("/api/recipes/$recipe") { with(bob) }.andExpect { status { isNotFound() } }
        mockMvc.get("/recipes/$recipe") { with(bob) }.andExpect { status { isNotFound() } }
        mockMvc.get("/api/recipes/$recipe/codeplug") { with(bob) }.andExpect { status { isNotFound() } }
        mockMvc.post("/api/recipes/$recipe/copy") { with(bob); with(csrf()) }.andExpect { status { isNotFound() } }

        share("user-bob-$tag").andExpect { status { isOk() } }.andReturn().response.contentAsString shouldContain "user-bob-$tag"
        val listed = json.readTree(mockMvc.get("/api/recipes/shared") { with(bob) }.andReturn().response.contentAsString).toList().single()
        listed["recipe"]["id"].asLong() shouldBe recipe
        listed["ownerName"].asString() shouldBe "user-alice-$tag"
        mockMvc.get("/api/recipes") { with(bob) }.andReturn().response.contentAsString shouldNotContain "Alice's $tag"
        mockMvc.get("/recipes") { with(bob) }.andReturn().response.contentAsString shouldContain "Alice's $tag"
        mockMvc.get("/recipes/$recipe") { with(bob) }.andExpect { status { isOk() } }
            .andReturn().response.contentAsString shouldContain "shared by user-alice-$tag"

        mockMvc.delete("/api/recipes/$recipe/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        sharedNames(bob).shouldBeEmpty()
        mockMvc.get("/recipes/$recipe") { with(bob) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `the viewer's preview is built from what the viewer can see, nothing private of the owner's`() {
        share("user-bob-$tag").andExpect { status { isOk() } }
        codeplug(alice)["counts"]["repeaters"].asInt() shouldBe 2
        codeplug(bob)["counts"]["repeaters"].asInt() shouldBe 0

        mockMvc.put("/api/sources/$open/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        val seen = codeplug(bob)
        seen["counts"]["repeaters"].asInt() shouldBe 1
        seen.toString() shouldContain "Openton $tag"
        seen.toString() shouldNotContain "Secretville"
        // The shared page's tabs (ADR-0048, decision 8): the sources on Selection, the targets without the owner's file.
        val page = listOf("", "/selection", "/filters", "/transforms", "/targets")
            .joinToString("") { mockMvc.get("/recipes/$recipe$it") { with(bob) }.andReturn().response.contentAsString }
        mockMvc.get("/recipes/$recipe/selection") { with(bob) }.andReturn().response.contentAsString.let {
            it shouldContain "Open $tag"
            it shouldContain "and 1 you cannot see"
        }
        page shouldNotContain "Private $tag"
        page shouldNotContain "Secretville"
        page shouldNotContain "made-up-base.txt"
        page shouldNotContain "Generate"
        mockMvc.get("/recipes/$recipe/codeplug") { with(bob) }.andExpect { status { isOk() } }
            .andReturn().response.contentAsString shouldNotContain "Secretville"
    }

    @Test
    fun `the copy is the viewer's own and leaves out base files and sources the viewer cannot see`() {
        share("user-bob-$tag").andExpect { status { isOk() } }
        mockMvc.put("/api/sources/$open/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }

        val copy = json.readTree(
            mockMvc.post("/api/recipes/$recipe/copy") { with(bob); with(csrf()) }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )
        val copied = copy["recipe"]
        val copyId = copied["id"].asLong()
        copyId shouldNotBe recipe
        copied["name"].asString() shouldBe "Alice's $tag (copy)"
        copied["spec"]["selection"]["sourceIds"].toList().map { it.asLong() } shouldContainExactly listOf(open)
        copied["spec"]["targetSettings"][baseTarget]["label"].asString() shouldBe "ABC"
        copied["spec"]["transforms"].toList().map { it["pluginId"].asString() } shouldContainExactly
            recipeJson(alice, recipe)["spec"]["transforms"].toList().map { it["pluginId"].asString() }
        copied["targets"].toList() shouldHaveSize 2
        copy["unseenSources"].asInt() shouldBe 1
        copy["filesLeftOut"].toList().map { it.asString() } shouldContainExactly listOf(baseTarget)
        copy["leftOut"].toList() shouldHaveSize 2
        mockMvc.get("/api/recipes/$copyId/files") { with(bob) }.andReturn().response.contentAsString shouldBe "[]"
        mockMvc.get("/api/recipes/$copyId") { with(alice) }.andExpect { status { isNotFound() } }

        // Later edits to either recipe do not reach the other.
        rename(bob, copyId, "Bob's $tag").andExpect { status { isOk() } }
        rename(alice, recipe, "Alice's renamed $tag", "$open, $private").andExpect { status { isOk() } }
        recipeJson(bob, copyId)["name"].asString() shouldBe "Bob's $tag"
        recipeJson(alice, recipe)["name"].asString() shouldBe "Alice's renamed $tag"

        // The page's copy names the next free copy and says what was left out.
        val redirect = mockMvc.post("/recipes/$recipe/copy") {
            with(bob); with(csrf())
            header("HX-Request", "true")
        }.andReturn().response.getHeader("HX-Redirect")!!
        redirect shouldContain "copied=true"
        val page = mockMvc.get(redirect) { with(bob) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "Alice's renamed $tag (copy)"
        page shouldContain "1 source of the original that you cannot see."
        page shouldContain "The uploaded file for Base file"
    }

    @Test
    fun `the viewer cannot generate from or change a shared recipe`() {
        share("user-bob-$tag").andExpect { status { isOk() } }
        mockMvc.post("/profile") {
            with(bob); with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "1234567")
        }

        mockMvc.post("/api/recipes/$recipe/generations") { with(bob); with(csrf()) }.andExpect { status { isNotFound() } }
        mockMvc.post("/recipes/$recipe/generations") { with(bob); with(csrf()) }.andExpect { status { isNotFound() } }
        rename(bob, recipe, "Taken $tag").andExpect { status { isNotFound() } }
        mockMvc.put("/api/recipes/$recipe/transforms") {
            with(bob); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = "[]"
        }.andExpect { status { isNotFound() } }
        mockMvc.put("/api/recipes/$recipe/targets/$baseTarget/settings") {
            with(bob); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"label": "XYZ"}"""
        }.andExpect { status { isNotFound() } }
        mockMvc.get("/api/recipes/$recipe/files") { with(bob) }.andExpect { status { isNotFound() } }
        mockMvc.delete("/api/recipes/$recipe") { with(bob); with(csrf()) }.andExpect { status { isNotFound() } }
        mockMvc.post("/recipes/$recipe/delete") { with(bob); with(csrf()) }.andExpect { status { isNotFound() } }
        mockMvc.get("/api/recipes/$recipe/shares") { with(bob) }.andExpect { status { isNotFound() } }
        mockMvc.put("/api/recipes/$recipe/shares/user-alice-$tag") { with(bob); with(csrf()) }.andExpect { status { isNotFound() } }
        recipeJson(alice, recipe)["name"].asString() shouldBe "Alice's $tag"

        // Copying is for recipes shared with you; your own you already have.
        mockMvc.post("/api/recipes/$recipe/copy") { with(alice); with(csrf()) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `sharing names someone who has logged in, other than the owner`() {
        share("nobody-$tag").andExpect { status { isBadRequest() } }
        share("user-alice-$tag").andExpect { status { isBadRequest() } }
        share("USER-BOB-$tag").andExpect { status { isOk() } }
        mockMvc.get("/api/recipes/$recipe/shares") { with(alice) }.andReturn().response.contentAsString shouldBe """["user-bob-$tag"]"""

        val card = mockMvc.post("/recipes/$recipe/shares") {
            with(alice); with(csrf())
            header("HX-Request", "true")
            param("username", "nobody-$tag")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        card shouldContain "No one called nobody-$tag has logged in yet."
        card shouldContain "user-bob-$tag"
    }

    private fun login(name: String): OidcLoginRequestPostProcessor =
        TestLogins.operator(name).also { mockMvc.get("/api/account/me") { with(it) } }

    private fun source(name: String, row: String): Long {
        val id = json.readTree(
            mockMvc.post("/api/sources") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "$name", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.multipart("/api/sources/$id/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", (header + "repeater,$row\n").toByteArray()))
            with(alice); with(csrf())
        }.andExpect { status { isCreated() } }
        return id
    }

    private fun aliceRecipe(): Long {
        val id = json.readTree(
            mockMvc.post("/api/recipes") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Alice's $tag", "targets": ["$baseTarget", "target-qdmr/qdmr-generic"], "sourceIds": [$open, $private]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.put("/api/recipes/$id/targets/$baseTarget/settings") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"label": "ABC"}"""
        }.andExpect { status { isOk() } }
        mockMvc.multipart(HttpMethod.PUT, "/api/recipes/$id/targets/$baseTarget/files/base") {
            file(MockMultipartFile("file", "made-up-base.txt", "text/plain", "made-up base".toByteArray()))
            with(alice); with(csrf())
        }.andExpect { status { isOk() } }
        return id
    }

    private fun share(username: String) =
        mockMvc.put("/api/recipes/$recipe/shares/$username") { with(alice); with(csrf()) }

    private fun sharedNames(login: OidcLoginRequestPostProcessor): List<String> =
        json.readTree(mockMvc.get("/api/recipes/shared") { with(login) }.andReturn().response.contentAsString).toList()
            .map { it["recipe"]["name"].asString() }

    private fun recipeJson(login: OidcLoginRequestPostProcessor, id: Long): JsonNode =
        json.readTree(mockMvc.get("/api/recipes/$id") { with(login) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    private fun codeplug(login: OidcLoginRequestPostProcessor): JsonNode =
        json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug") { with(login) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    /** Renames a recipe through the API, keeping the rest of its form. */
    private fun rename(login: OidcLoginRequestPostProcessor, id: Long, name: String, sourceIds: String = "$open") =
        mockMvc.put("/api/recipes/$id") {
            with(login); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "$name", "targets": ["$baseTarget", "target-qdmr/qdmr-generic"], "sourceIds": [$sourceIds]}"""
        }
}
