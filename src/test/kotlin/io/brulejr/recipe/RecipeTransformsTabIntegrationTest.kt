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
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 13c: transforms one at a time, each step's settings in a tracked form with the save bar (ADR-0048). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class RecipeTransformsTabIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}")

    /** A recipe whose chain is Names (template `{tg}`, abbreviations `Wide=Wd`) then Order. */
    private fun recipe(login: OidcLoginRequestPostProcessor): Long {
        val id = json.readTree(
            mockMvc.post("/api/recipes") {
                with(login)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Steps ${UUID.randomUUID()}", "targets": ["target-qdmr/qdmr-generic"]}"""
            }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.put("/api/recipes/$id/transforms") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """[{"pluginId": "transform-names", "params": {"template": "{tg}", "abbreviations": "Wide=Wd"}},
                {"pluginId": "transform-order"}]"""
        }.andExpect { status { isOk() } }
        return id
    }

    private fun get(login: OidcLoginRequestPostProcessor, path: String, htmx: Boolean = false): String =
        mockMvc.get(path) {
            with(login)
            if (htmx) header("HX-Request", "true")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    @Test
    fun `each step is a row with its settings in one line, none open`() {
        val alice = user()
        val id = recipe(alice)

        val html = get(alice, "/recipes/$id/transforms")
        html shouldContain "DMR channel name: {tg} · Abbreviations: Wide=Wd"
        html shouldContain "aria-label=\"Edit Channels\""
        html shouldContain "hx-get=\"/recipes/$id/transforms/0\""
        html shouldNotContain "data-save-bar"
    }

    @Test
    fun `Edit opens only that step's settings, tracked, with the save bar`() {
        val alice = user()
        val id = recipe(alice)

        for (html in listOf(get(alice, "/recipes/$id/transforms/0", htmx = true), get(alice, "/recipes/$id/transforms?edit=0"))) {
            Regex("data-save-bar>").findAll(html).count() shouldBe 1
            html shouldContain "id=\"transform-editor\""
            html shouldContain Regex("name=\"param.template\" value=\"\\{tg\\}\"[^>]*data-saved=\"\\{tg\\}\"")
            html shouldContain "data-field=\"abbreviations\""
            html shouldContain "data-field-undo"
            // The open step has no Edit; the others keep theirs.
            html shouldNotContain "aria-label=\"Edit Channels\""
        }
        mockMvc.get("/recipes/$id/transforms/0") { with(alice) }.andExpect { redirectedUrl("/recipes/$id/transforms?edit=0") }
    }

    @Test
    fun `a saved step closes, its row changes, and the Codeplug is told to reload`() {
        val alice = user()
        val id = recipe(alice)

        val result = mockMvc.post("/recipes/$id/transforms/0") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("param.template", "{city} {tg}")
            param("param.abbreviations", "Wide=Wd")
        }.andExpect {
            status { isOk() }
            header { string("HX-Push-Url", "/recipes/$id/transforms") }
        }.andReturn().response
        result.getHeader("HX-Trigger")!! shouldContain "recipe-chain-changed"
        val html = result.contentAsString
        html shouldContain "DMR channel name: {city} {tg}"
        html shouldContain "Transform saved"
        html shouldNotContain "data-save-bar"
    }

    @Test
    fun `a bad value keeps the step open with the error by its field`() {
        val alice = user()
        val id = recipe(alice)

        val html = mockMvc.post("/recipes/$id/transforms/0") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("param.template", "{town}")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        html shouldContain "data-save-bar-errors"
        html shouldContain Regex("name=\"param.template\" value=\"\\{town\\}\"[^>]*data-saved=\"\\{tg\\}\"")
        html shouldContain "is-invalid"
        // Nothing saved: the row still shows the old settings.
        html shouldContain "DMR channel name: {tg}"
    }

    @Test
    fun `Cancel closes the step`() {
        val alice = user()
        val id = recipe(alice)

        val html = get(alice, "/recipes/$id/transforms/chain", htmx = true)
        html shouldContain "id=\"recipe-transforms\""
        html shouldNotContain "data-save-bar"
        mockMvc.get("/recipes/$id/transforms/chain") { with(alice) }.andExpect { redirectedUrl("/recipes/$id/transforms") }
    }
}
