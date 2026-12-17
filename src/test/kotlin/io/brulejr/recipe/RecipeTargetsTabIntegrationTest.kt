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
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 13d: targets in one place, saved at once, and one target's settings at a time, tracked (ADR-0048). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, BaseFileTargetConfiguration::class)
class RecipeTargetsTabIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val baseTarget = "${BaseFileTarget.ID}/${BaseFileTarget.PROFILE}"
    private val generic = "target-qdmr/qdmr-generic"

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}")

    private fun recipe(login: OidcLoginRequestPostProcessor, vararg targets: String): Long = json.readTree(
        mockMvc.post("/api/recipes") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Targets ${UUID.randomUUID()}", "targets": [${targets.joinToString(", ") { "\"$it\"" }}]}"""
        }.andReturn().response.contentAsString,
    )["id"].asLong()

    private fun targets(login: OidcLoginRequestPostProcessor, id: Long): List<String> =
        json.readTree(mockMvc.get("/api/recipes/$id") { with(login) }.andReturn().response.contentAsString)["targets"]
            .toList().map { node -> if (node.isString) node.asString() else node["value"].asString() }

    private fun change(login: OidcLoginRequestPostProcessor, id: Long, op: String, index: Int? = null, add: String? = null): String =
        mockMvc.post("/recipes/$id/targets") {
            with(login)
            with(csrf())
            header("HX-Request", "true")
            param("op", op)
            index?.let { param("index", it.toString()) }
            add?.let { param("addTarget", it) }
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    private fun page(login: OidcLoginRequestPostProcessor, path: String, htmx: Boolean = false): String =
        mockMvc.get(path) {
            with(login)
            if (htmx) header("HX-Request", "true")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    @Test
    fun `the target list is on the Targets tab, and adding, moving and removing are saved at once`() {
        val alice = user()
        val id = recipe(alice, generic)

        Regex("id=\"recipe-target-list\"").findAll(page(alice, "/recipes/$id/targets")).count() shouldBe 1
        val added = change(alice, id, "add", add = baseTarget)
        targets(alice, id) shouldContainExactly listOf(generic, baseTarget)
        // The header's targets follow, out of band.
        added shouldContain "hx-swap-oob=\"outerHTML:#recipe-header\""
        added shouldContain Regex("id=\"recipe-targets-list\">.*<li>[^<]*Base-file radio</li>")
        change(alice, id, "up", index = 1)
        targets(alice, id) shouldContainExactly listOf(baseTarget, generic)
        change(alice, id, "remove", index = 0)
        targets(alice, id) shouldContainExactly listOf(generic)
    }

    @Test
    fun `the last target cannot be removed`() {
        val alice = user()
        val id = recipe(alice, generic)

        page(alice, "/recipes/$id/targets") shouldContain Regex("aria-label=\"Remove [^\"]+\" disabled")
        change(alice, id, "remove", index = 0) shouldContain "Add at least one target."
        targets(alice, id) shouldContainExactly listOf(generic)
    }

    @Test
    fun `removing a target with uploaded files asks first and deletes its files`() {
        val alice = user()
        val id = recipe(alice, generic, baseTarget)

        page(alice, "/recipes/$id/targets") shouldNotContain "Its uploaded files and codeplug edits go with it."
        mockMvc.multipart("/recipes/$id/target-files") {
            file(MockMultipartFile("file", "base.txt", "text/plain", "MADE UP".toByteArray()))
            param("target", baseTarget)
            param("key", "base")
            header("HX-Request", "true")
            with(alice)
            with(csrf())
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString shouldContain "File uploaded"
        page(alice, "/recipes/$id/targets") shouldContain "Its uploaded files and codeplug edits go with it."
        change(alice, id, "remove", index = 1)
        change(alice, id, "add", add = baseTarget)
        // Back on the recipe, it has no file.
        page(alice, "/recipes/$id/targets?target=$baseTarget") shouldContain "Not uploaded yet"
    }

    @Test
    fun `a pill per target with settings, marked when a required file is missing, chooses whose settings show`() {
        val alice = user()
        val id = recipe(alice, generic, baseTarget)

        val html = page(alice, "/recipes/$id/targets")
        html shouldContain "data-target-pill=\"$baseTarget\""
        html shouldContain "A required file is missing"
        page(alice, "/recipes/$id/targets?target=$baseTarget") shouldContain "id=\"target-settings-form\""
        val fragment = page(alice, "/recipes/$id/target-settings?target=$baseTarget", htmx = true)
        fragment shouldContain "id=\"recipe-target-settings\""
        fragment shouldNotContain "id=\"recipe-target-list\""
        mockMvc.get("/recipes/$id/target-settings?target=$baseTarget") { with(alice) }
            .andExpect { redirectedUrl("/recipes/$id/targets?target=$baseTarget") }
    }

    @Test
    fun `a target's values are tracked, and saving them stays on that target saying Saved`() {
        val alice = user()
        val id = recipe(alice, generic, baseTarget)

        val html = page(alice, "/recipes/$id/targets?target=$baseTarget")
        html shouldContain Regex("<form [^>]*id=\"target-settings-form\" data-save-bar>")
        html shouldContain "data-field=\"label\""
        html shouldContain Regex("name=\"param.label\" value=\"\"[^>]*data-saved=\"\"")

        val saved = mockMvc.post("/recipes/$id/target-settings") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("target", baseTarget)
            param("param.label", "UPPER")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        saved shouldContain "data-save-bar-saved"
        saved shouldContain Regex("name=\"param.label\" value=\"UPPER\"[^>]*data-saved=\"UPPER\"")
        saved shouldContain Regex("class=\"nav-link active\"[^>]*data-target-pill=\"$baseTarget\"|data-target-pill=\"$baseTarget\"")

        val refused = mockMvc.post("/recipes/$id/target-settings") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("target", baseTarget)
            param("param.label", "lower")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        refused shouldContain "data-save-bar-errors"
        refused shouldContain Regex("name=\"param.label\" value=\"lower\"[^>]*data-saved=\"UPPER\"")
    }
}
