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
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 13a: the recipe page in tabs, each its own URL (ADR-0048). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, BaseFileTargetConfiguration::class)
class RecipeTabsIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val baseTarget = "${BaseFileTarget.ID}/${BaseFileTarget.PROFILE}"
    private val generic = "target-qdmr/qdmr-generic"

    /** Each tab, by the label on its link, and a mark only its own content carries. */
    private val tabs = mapOf(
        "overview" to Tab("", "Overview", "id=\"recipe-target-runs\""),
        "selection" to Tab("/selection", "Selection", "id=\"recipe-form\""),
        "transforms" to Tab("/transforms", "Transforms", "id=\"recipe-transforms\""),
        "targets" to Tab("/targets", "Targets", "id=\"recipe-target-settings\""),
        "sharing" to Tab("/sharing", "Sharing", "id=\"recipe-sharing\""),
    )

    private data class Tab(val path: String, val label: String, val mark: String)

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}")

    private fun recipe(login: OidcLoginRequestPostProcessor, name: String = "Tabs ${UUID.randomUUID()}"): Long = json.readTree(
        mockMvc.post("/api/recipes") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "$name", "targets": ["$generic", "$baseTarget"], "includeSimplex": true}"""
        }.andReturn().response.contentAsString,
    )["id"].asLong()

    private fun page(login: OidcLoginRequestPostProcessor, path: String): String =
        mockMvc.get(path) { with(login) }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    @Test
    fun `each tab is its own URL, marked current, holding only its own content`() {
        val alice = user()
        val name = "Tabs ${UUID.randomUUID()}"
        val id = recipe(alice, name)

        tabs.forEach { (key, tab) ->
            val html = page(alice, "/recipes/$id${tab.path}")
            html shouldContain "<h1 id=\"recipe-name\">$name</h1>"
            html shouldContain "Any radio qdmr supports"
            html shouldContain "Base-file radio"
            // Every tab's link is there; only this one is current.
            tabs.values.forEach { other -> html shouldContain "href=\"/recipes/$id${other.path}\" data-tab=\"" }
            Regex("aria-current=\"page\"").findAll(html).count() shouldBe 1
            html shouldContain Regex("data-tab=\"$key\"\\s+aria-current=\"page\">")
            tabs.forEach { (otherKey, other) -> if (otherKey == key) html shouldContain other.mark else html shouldNotContain other.mark }
        }
    }

    @Test
    fun `only Overview and Transforms build the Codeplug`() {
        val alice = user()
        val id = recipe(alice)

        tabs.forEach { (key, tab) ->
            val html = page(alice, "/recipes/$id${tab.path}")
            if (key == "overview" || key == "transforms") {
                html shouldContain "id=\"codeplug-preview\" hx-get=\"/recipes/$id/codeplug\""
            } else {
                html shouldNotContain "codeplug-preview"
            }
        }
        // The Selection, Targets and Sharing tabs don't select from the pool: no counts.
        page(alice, "/recipes/$id/selection") shouldNotContain "repeaters and"
        page(alice, "/recipes/$id") shouldContain "repeaters and"
    }

    @Test
    fun `the recipe's own URL is still the recipe, on Overview`() {
        val alice = user()
        val id = recipe(alice)

        val html = page(alice, "/recipes/$id")
        html shouldContain Regex("data-tab=\"overview\"\\s+aria-current=\"page\">")
        html shouldContain "Generate"
    }

    @Test
    fun `each action answers on its own tab`() {
        val alice = user()
        val id = recipe(alice)

        // The Selection form: saved, back to Selection; refused, the form again.
        mockMvc.post("/recipes/$id") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("name", "Renamed ${UUID.randomUUID()}")
            param("targets", generic)
        }.andExpect { header { string("HX-Redirect", "/recipes/$id/selection") } }
        mockMvc.post("/recipes/$id") {
            with(alice)
            with(csrf())
            param("name", "Renamed again")
            param("targets", generic)
        }.andExpect { redirectedUrl("/recipes/$id/selection") }
        val refused = mockMvc.post("/recipes/$id") {
            with(alice)
            with(csrf())
            param("name", "")
            param("targets", generic)
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        refused shouldContain Regex("data-tab=\"selection\"\\s+aria-current=\"page\">")
        refused shouldContain "is-invalid"

        // The target list's buttons give the form back.
        mockMvc.post("/recipes/$id/targets") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("name", "Kept")
            param("targets", generic)
            param("op", "add")
            param("addTarget", baseTarget)
        }.andReturn().response.contentAsString shouldContain "id=\"recipe-form\""

        // Transforms.
        mockMvc.post("/recipes/$id/transforms") {
            with(alice)
            with(csrf())
            param("op", "add")
            param("addTransform", "transform-names")
        }.andExpect { redirectedUrl("/recipes/$id/transforms") }
        mockMvc.post("/recipes/$id/transforms/0") {
            with(alice)
            with(csrf())
            param("param.template", "{city} {tg}")
        }.andExpect { redirectedUrl("/recipes/$id/transforms") }

        // Targets, with the base-file target back on the recipe.
        mockMvc.post("/recipes/$id") {
            with(alice)
            with(csrf())
            param("name", "Targets again")
            param("targets", generic)
            param("targets", baseTarget)
        }.andExpect { redirectedUrl("/recipes/$id/selection") }
        mockMvc.post("/recipes/$id/target-settings") {
            with(alice)
            with(csrf())
            param("target", baseTarget)
            param("param.label", "UPPER")
        }.andExpect { redirectedUrl("/recipes/$id/targets") }
        val badLabel = mockMvc.post("/recipes/$id/target-settings") {
            with(alice)
            with(csrf())
            param("target", baseTarget)
            param("param.label", "lower")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        badLabel shouldContain Regex("data-tab=\"targets\"\\s+aria-current=\"page\">")
        badLabel shouldContain "is not in the expected format"
        mockMvc.post("/recipes/$id/target-files/delete") {
            with(alice)
            with(csrf())
            param("target", baseTarget)
            param("key", "base")
        }.andExpect { redirectedUrl("/recipes/$id/targets") }

        // Sharing answers with its card.
        mockMvc.post("/recipes/$id/shares") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("username", "nobody-${UUID.randomUUID()}")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString shouldContain "id=\"recipe-sharing\""
    }

    @Test
    fun `another user's recipe is not found on any tab`() {
        val alice = user()
        val mallory = user()
        val id = recipe(alice)

        tabs.values.forEach { tab -> mockMvc.get("/recipes/$id${tab.path}") { with(mallory) }.andExpect { status { isNotFound() } } }
    }
}
