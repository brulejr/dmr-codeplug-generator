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

/** Step 13b: the Selection tab in panels, with tracked fields and a save bar (ADR-0048). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, BaseFileTargetConfiguration::class)
class RecipeSelectionTabIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val baseTarget = "${BaseFileTarget.ID}/${BaseFileTarget.PROFILE}"
    private val generic = "target-qdmr/qdmr-generic"

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}")

    private fun recipe(login: OidcLoginRequestPostProcessor, name: String): Long = json.readTree(
        mockMvc.post("/api/recipes") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "$name", "targets": ["$generic"], "includeSimplex": true, "networks": "BrandMeister"}"""
        }.andReturn().response.contentAsString,
    )["id"].asLong()

    private fun page(login: OidcLoginRequestPostProcessor, path: String, htmx: Boolean = false): String =
        mockMvc.get(path) {
            with(login)
            if (htmx) header("HX-Request", "true")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    private fun save(login: OidcLoginRequestPostProcessor, id: Long, vararg params: Pair<String, String>): String =
        mockMvc.post("/recipes/$id") {
            with(login)
            with(csrf())
            header("HX-Request", "true")
            params.forEach { (key, value) -> param(key, value) }
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    @Test
    fun `the Selection tab is panels of tracked fields with a save bar`() {
        val alice = user()
        val name = "Panels ${UUID.randomUUID()}"
        val id = recipe(alice, name)

        val html = page(alice, "/recipes/$id/selection")
        listOf("name", "places", "channels", "networks", "contacts", "targets").forEach { html shouldContain "data-panel=\"$it\"" }
        html shouldContain Regex("<form id=\"recipe-form\"[^>]*data-save-bar")
        html shouldContain "id=\"recipe-save-bar\""
        // Each field carries its saved value, for marking it changed and undoing it.
        html shouldContain Regex("name=\"name\" value=\"$name\"[^>]*data-saved=\"$name\"")
        html shouldContain Regex("name=\"networks\" value=\"BrandMeister\"[^>]*data-saved=\"BrandMeister\"")
        html shouldContain Regex("id=\"recipe-simplex\"\\s+checked\\s+data-saved=\"true\"")
        html shouldContain "data-field-undo"
        html shouldContain "class=\"tab-changed\""
        // Nothing changed yet: the target list isn't marked.
        html shouldNotContain Regex("data-field=\"targets\"[^>]*data-dirty")
    }

    @Test
    fun `a save stays on the tab, says Saved, and sends the new counts and header`() {
        val alice = user()
        val id = recipe(alice, "Before ${UUID.randomUUID()}")
        val renamed = "After ${UUID.randomUUID()}"

        val html = save(alice, id, "name" to renamed, "targets" to generic, "targets" to baseTarget, "includeSimplex" to "true")
        html shouldContain "id=\"recipe-form\""
        html shouldContain "data-save-bar-saved"
        // The saved values are the form's new baseline.
        html shouldContain Regex("name=\"name\" value=\"$renamed\"[^>]*data-saved=\"$renamed\"")
        html shouldContain "hx-swap-oob=\"outerHTML:#recipe-selection-counts\""
        html shouldContain "hx-swap-oob=\"outerHTML:#recipe-header\""
        html shouldContain "<h1 id=\"recipe-name\">$renamed</h1>"
        html shouldContain "Base-file radio"
        page(alice, "/recipes/$id/selection") shouldContain "<h1 id=\"recipe-name\">$renamed</h1>"
    }

    @Test
    fun `a bad value comes back by its field and nothing is saved`() {
        val alice = user()
        val name = "Kept ${UUID.randomUUID()}"
        val id = recipe(alice, name)

        val html = save(alice, id, "name" to "Changed", "targets" to generic, "contactLimit" to "lots")
        html shouldContain Regex("name=\"contactLimit\"[^>]*class=\"form-control is-invalid\"")
        html shouldContain "data-save-bar-errors"
        html shouldNotContain "data-save-bar-saved"
        // The typed value stays, against the saved one.
        html shouldContain Regex("name=\"name\" value=\"Changed\"[^>]*data-saved=\"$name\"")
        page(alice, "/recipes/$id/selection") shouldContain "<h1 id=\"recipe-name\">$name</h1>"
    }

    @Test
    fun `Cancel gives the saved values back`() {
        val alice = user()
        val name = "Cancel ${UUID.randomUUID()}"
        val id = recipe(alice, name)

        val html = page(alice, "/recipes/$id/selection/form", htmx = true)
        html shouldContain "id=\"recipe-form\""
        html shouldContain Regex("name=\"name\" value=\"$name\"[^>]*data-saved=\"$name\"")
        html shouldNotContain "data-save-bar-saved"
        // Without htmx it is the tab.
        mockMvc.get("/recipes/$id/selection/form") { with(alice) }.andExpect { redirectedUrl("/recipes/$id/selection") }
    }

    @Test
    fun `a changed target list is marked, and its Undo gives the saved list back`() {
        val alice = user()
        val id = recipe(alice, "Targets ${UUID.randomUUID()}")

        val added = mockMvc.post("/recipes/$id/targets") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("name", "Typed")
            param("targets", generic)
            param("op", "add")
            param("addTarget", baseTarget)
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        added shouldContain Regex("data-field=\"targets\"[^>]*data-dirty")
        added shouldContain "name=\"targets\" value=\"$baseTarget\""

        val undone = mockMvc.post("/recipes/$id/targets") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("name", "Typed")
            param("targets", generic)
            param("targets", baseTarget)
            param("op", "reset")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        undone shouldNotContain Regex("data-field=\"targets\"[^>]*data-dirty")
        undone shouldNotContain "name=\"targets\" value=\"$baseTarget\""
        // Undo puts back only the list: the typed name stays.
        undone shouldContain "name=\"name\" value=\"Typed\""
    }

    @Test
    fun `the new-recipe form uses the name and target sections, untracked`() {
        // A new recipe asks only its name and targets (ADR-0048, amendment for 13a); the rest is chosen on Selection.
        val html = page(user(), "/recipes/new")
        html shouldContain "id=\"recipe-form\""
        html shouldContain "data-field=\"name\""
        html shouldContain "data-field=\"targets\""
        listOf("Sources and places", "Networks and modes", "Channel defaults", "DMR contacts").forEach { html shouldNotContain it }
        html shouldNotContain "data-saved="
        html shouldNotContain "data-save-bar"
        Regex("data-field-undo").findAll(html).count() shouldBe 0
    }
}
