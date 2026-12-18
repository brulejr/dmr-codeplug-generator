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
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 13f: Sources and Filters as two tabs, each saving only its own fields (ADR-0048, amendment for 13f). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, BaseFileTargetConfiguration::class)
class RecipeFiltersTabIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val generic = "target-qdmr/qdmr-generic"

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}")

    private fun recipe(login: OidcLoginRequestPostProcessor, name: String): Long = json.readTree(
        mockMvc.post("/api/recipes") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "$name", "targets": ["$generic"], "includeSimplex": true, "networks": "BrandMeister",
                "regions": "VT", "contactsEnabled": true, "contactCountries": "United States", "contactLimit": "500"}"""
        }.andReturn().response.contentAsString,
    )["id"].asLong()

    private fun api(login: OidcLoginRequestPostProcessor, id: Long): JsonNode =
        json.readTree(mockMvc.get("/api/recipes/$id") { with(login) }.andReturn().response.contentAsString)

    private fun page(login: OidcLoginRequestPostProcessor, path: String, htmx: Boolean = false): String =
        mockMvc.get(path) {
            with(login)
            if (htmx) header("HX-Request", "true")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    private fun save(login: OidcLoginRequestPostProcessor, path: String, vararg params: Pair<String, String>): String =
        mockMvc.post(path) {
            with(login)
            with(csrf())
            header("HX-Request", "true")
            params.forEach { (key, value) -> param(key, value) }
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    @Test
    fun `the Filters tab is panels of tracked fields with a save bar`() {
        val alice = user()
        val id = recipe(alice, "Filters ${UUID.randomUUID()}")

        val html = page(alice, "/recipes/$id/filters")
        html shouldContain Regex("data-tab=\"filters\"\\s+aria-current=\"page\">")
        html shouldContain "id=\"recipe-selection-counts\""
        listOf("places", "networks", "channels").forEach { html shouldContain "data-panel=\"$it\"" }
        listOf("name", "sources", "contacts").forEach { html shouldNotContain "data-panel=\"$it\"" }
        // The country, regions and simplex panel is titled Repeaters, no longer the vague Places (#75).
        html shouldContain "<span id=\"panel-places\">Repeaters</span>"
        html shouldNotContain ">Places</span>"
        html shouldContain Regex("<form id=\"recipe-filters-form\"[^>]*hx-post=\"/recipes/$id/filters\"[^>]*data-save-bar")
        html shouldContain "id=\"recipe-filters-save-bar\""
        html shouldContain Regex("name=\"networks\" value=\"BrandMeister\"[^>]*data-saved=\"BrandMeister\"")
        html shouldContain Regex("name=\"regions\" value=\"VT\"[^>]*data-saved=\"VT\"")
        html shouldContain Regex("id=\"recipe-simplex\"\\s+checked\\s+data-saved=\"true\"")
    }

    @Test
    fun `each tab saves only its own fields`() {
        val alice = user()
        val name = "Own fields ${UUID.randomUUID()}"
        val id = recipe(alice, name)

        // Filters: without the name, sources or contacts in the post, those stay as saved.
        val filters = save(alice, "/recipes/$id/filters", "regions" to "NH", "networks" to "TGIF", "modes" to "DMR", "power" to "LOW",
            "bandwidth" to "NARROW")
        filters shouldContain "data-save-bar-saved"
        filters shouldContain "hx-swap-oob=\"outerHTML:#recipe-selection-counts\""
        filters shouldContain Regex("name=\"regions\" value=\"NH\"[^>]*data-saved=\"NH\"")
        api(alice, id).let {
            it["name"].asString() shouldBe name
            it["spec"]["selection"]["regions"].toList().map { r -> r.asString() } shouldBe listOf("US-NH")
            it["spec"]["selection"]["includeSimplex"].asBoolean() shouldBe false
            it["spec"]["selection"]["modes"].toList().map { m -> m.asString() } shouldBe listOf("DMR")
            it["spec"]["contacts"]["enabled"].asBoolean() shouldBe true
            it["spec"]["contacts"]["limit"].asInt() shouldBe 500
        }

        // Sources: without the filters in the post, they stay as saved.
        val renamed = "Renamed ${UUID.randomUUID()}"
        save(alice, "/recipes/$id", "name" to renamed) shouldContain "data-save-bar-saved"
        api(alice, id).let {
            it["name"].asString() shouldBe renamed
            it["spec"]["selection"]["regions"].toList().map { r -> r.asString() } shouldBe listOf("US-NH")
            it["spec"]["selection"]["networks"].toList().map { n -> n.asString() } shouldBe listOf("TGIF")
            it["spec"]["expansion"]["power"].asString() shouldBe "LOW"
            it["spec"]["contacts"]["enabled"].asBoolean() shouldBe false
        }
        // Without htmx, a save comes back to its tab.
        mockMvc.post("/recipes/$id/filters") {
            with(alice)
            with(csrf())
            param("modes", "FM")
        }.andExpect { redirectedUrl("/recipes/$id/filters") }
    }

    @Test
    fun `a bad filter comes back by its field and nothing is saved`() {
        val alice = user()
        val id = recipe(alice, "Bad ${UUID.randomUUID()}")

        val html = save(alice, "/recipes/$id/filters", "regions" to "NH", "power" to "MAX")
        html shouldContain "id=\"recipe-filters-form\""
        html shouldContain "data-save-bar-errors"
        html shouldNotContain "data-save-bar-saved"
        // The typed value stays, against the saved one.
        html shouldContain Regex("name=\"regions\" value=\"NH\"[^>]*data-saved=\"VT\"")
        api(alice, id)["spec"]["selection"]["regions"].toList().map { it.asString() } shouldBe listOf("US-VT")
    }

    @Test
    fun `Cancel gives the saved filters back`() {
        val alice = user()
        val id = recipe(alice, "Cancel ${UUID.randomUUID()}")

        val html = page(alice, "/recipes/$id/filters/form", htmx = true)
        html shouldContain "id=\"recipe-filters-form\""
        html shouldContain Regex("name=\"regions\" value=\"VT\"[^>]*data-saved=\"VT\"")
        html shouldNotContain "data-save-bar-saved"
        mockMvc.get("/recipes/$id/filters/form") { with(alice) }.andExpect { redirectedUrl("/recipes/$id/filters") }
    }

    @Test
    fun `another user cannot see or save the filters`() {
        val alice = user()
        val bob = user()
        val id = recipe(alice, "Private ${UUID.randomUUID()}")

        mockMvc.get("/recipes/$id/filters") { with(bob) }.andExpect { status { isNotFound() } }
        mockMvc.get("/recipes/$id/filters/form") { with(bob); header("HX-Request", "true") }.andExpect { status { isNotFound() } }
        mockMvc.post("/recipes/$id/filters") {
            with(bob)
            with(csrf())
            header("HX-Request", "true")
            param("regions", "NH")
        }.andExpect { status { isNotFound() } }
        api(alice, id)["spec"]["selection"]["regions"].toList().map { it.asString() } shouldBe listOf("US-VT")
    }
}
