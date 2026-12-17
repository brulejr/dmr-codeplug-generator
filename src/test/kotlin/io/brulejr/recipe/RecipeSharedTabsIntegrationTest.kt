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
import io.kotest.matchers.shouldBe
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
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 13e: a recipe shared with the viewer, in the same tabs, read-only (ADR-0048, decision 8). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, BaseFileTargetConfiguration::class)
class RecipeSharedTabsIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val baseTarget = "${BaseFileTarget.ID}/${BaseFileTarget.PROFILE}"
    private val generic = "target-qdmr/qdmr-generic"
    private val tag = UUID.randomUUID().toString().take(8)
    private val tabs = listOf("overview" to "", "selection" to "/selection", "filters" to "/filters", "transforms" to "/transforms", "targets" to "/targets")

    private fun login(name: String): OidcLoginRequestPostProcessor =
        TestLogins.operator(name).also { mockMvc.get("/api/account/me") { with(it) } }

    /** Alice's recipe, with a target setting and a made-up base file, shared with Bob. */
    private fun shared(alice: OidcLoginRequestPostProcessor, bob: String): Long {
        val id = json.readTree(
            mockMvc.post("/api/recipes") {
                with(alice); with(csrf()); contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Shared $tag", "targets": ["$generic", "$baseTarget"], "regions": "VT", "includeSimplex": true}"""
            }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.put("/api/recipes/$id/targets/$baseTarget/settings") {
            with(alice); with(csrf()); contentType = MediaType.APPLICATION_JSON; content = """{"label": "ABC"}"""
        }.andExpect { status { isOk() } }
        mockMvc.multipart(HttpMethod.PUT, "/api/recipes/$id/targets/$baseTarget/files/base") {
            file(MockMultipartFile("file", "alices-base-$tag.txt", "text/plain", "MADE UP".toByteArray()))
            with(alice); with(csrf())
        }.andExpect { status { isOk() } }
        mockMvc.put("/api/recipes/$id/shares/user-$bob") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        return id
    }

    private fun page(login: OidcLoginRequestPostProcessor, path: String): String =
        mockMvc.get(path) { with(login) }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    @Test
    fun `the viewer gets four tabs, read-only, without Sharing`() {
        val alice = login("alice-$tag")
        val bob = login("bob-$tag")
        val id = shared(alice, "bob-$tag")

        tabs.forEach { (key, path) ->
            val html = page(bob, "/recipes/$id$path")
            html shouldContain "shared by user-alice-$tag"
            html shouldContain Regex("data-tab=\"$key\"\\s+aria-current=\"page\">")
            (tabs.map { it.first } + "edits").forEach { other -> html shouldContain "data-tab=\"$other\"" }
            html shouldNotContain "data-tab=\"sharing\""
            // No form but Copy (and the layout's own sign-out): no save bar, no Delete, no fields.
            html shouldNotContain "data-save-bar"
            html shouldNotContain "id=\"recipe-form\""
            html shouldNotContain "/delete\""
            Regex("<form ").findAll(html).count() shouldBe Regex("<form [^>]*action=\"(/recipes/$id/copy|/logout)\"").findAll(html).count()
            Regex("<(input|select|textarea) ").findAll(html).count() shouldBe Regex("<input type=\"hidden\"").findAll(html).count()
            // The owner's file stays theirs.
            html shouldNotContain "alices-base-$tag.txt"
        }
        page(bob, "/recipes/$id/selection") shouldContain "id=\"shared-recipe-selection\""
        page(bob, "/recipes/$id/transforms").let {
            it shouldContain "id=\"shared-recipe-transforms\""
            it shouldContain "id=\"codeplug-preview\""
        }
        page(bob, "/recipes/$id/targets").let {
            it shouldContain "id=\"shared-recipe-targets\""
            it shouldContain "ABC"
            it shouldContain "the owner's file stays theirs"
        }
        // The Edits tab is theirs to see, read-only (ADR-0045): no form but Copy's, and no Reset.
        page(bob, "/recipes/$id/edits").let {
            it shouldContain Regex("data-tab=\"edits\"\\s+aria-current=\"page\">")
            it shouldContain "shared by user-alice-$tag"
            it shouldContain "read-only"
            it shouldNotContain "data-tab=\"sharing\""
            it shouldNotContain "/codeplug/edit/reset"
            it shouldNotContain "name=\"f.name\""
        }
        // Sharing is the owner's: the viewer lands on Overview.
        mockMvc.get("/recipes/$id/sharing") { with(bob) }.andExpect { redirectedUrl("/recipes/$id") }
    }

    @Test
    fun `each tab's actions are still refused for the viewer`() {
        val alice = login("alice-$tag")
        val bob = login("bob-$tag")
        val id = shared(alice, "bob-$tag")
        fun post(path: String, vararg params: Pair<String, String>) = mockMvc.post(path) {
            with(bob); with(csrf()); header("HX-Request", "true"); params.forEach { (k, v) -> param(k, v) }
        }.andExpect { status { isNotFound() } }

        post("/recipes/$id", "name" to "Taken", "targets" to generic)
        post("/recipes/$id/targets", "op" to "add", "addTarget" to generic)
        post("/recipes/$id/transforms", "op" to "add", "addTransform" to "transform-names")
        post("/recipes/$id/transforms/0", "param.template" to "{tg}")
        post("/recipes/$id/target-settings", "target" to baseTarget, "param.label" to "XYZ")
        post("/recipes/$id/target-files/delete", "target" to baseTarget, "key" to "base")
        post("/recipes/$id/shares", "username" to "user-alice-$tag")
        post("/recipes/$id/delete")
        listOf("/selection/form", "/transforms/chain", "/transforms/0", "/target-settings?target=$baseTarget").forEach {
            mockMvc.get("/recipes/$id$it") { with(bob); header("HX-Request", "true") }.andExpect { status { isNotFound() } }
        }
        // Nothing changed for Alice.
        json.readTree(mockMvc.get("/api/recipes/$id") { with(alice) }.andReturn().response.contentAsString)["name"].asString() shouldBe "Shared $tag"
    }

    @Test
    fun `Copy works from every tab`() {
        val alice = login("alice-$tag")
        val bob = login("bob-$tag")
        val id = shared(alice, "bob-$tag")

        tabs.forEach { (_, path) ->
            page(bob, "/recipes/$id$path") shouldContain "<form method=\"post\" action=\"/recipes/$id/copy\" hx-post=\"/recipes/$id/copy\">"
        }
        val to = mockMvc.post("/recipes/$id/copy") { with(bob); with(csrf()); header("HX-Request", "true") }
            .andExpect { status { isOk() } }.andReturn().response.getHeader("HX-Redirect")!!
        to shouldContain Regex("^/recipes/\\d+\\?copied=true")
        val copy = to.substringAfter("/recipes/").substringBefore('?').toLong()
        // The copy is Bob's own: the owner's tabs, with Sharing and Delete.
        page(bob, "/recipes/$copy").let {
            it shouldContain "data-tab=\"sharing\""
            it shouldContain "/recipes/$copy/delete"
            it shouldNotContain "shared by"
        }
    }
}
