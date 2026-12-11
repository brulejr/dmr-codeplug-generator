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

package io.brulejr.catalog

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
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Pool editing through the API and the pages (ADR-0022). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class PoolEditWebIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("edit-${UUID.randomUUID()}")

    private fun addRepeater(login: OidcLoginRequestPostProcessor, body: String = """{"rxMhz": "448.575", "txMhz": "443.575", "mode": "DMR", "name": "Hand made", "colorCode": 1}"""): Long {
        val created = mockMvc.post("/api/pool/repeaters") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        return json.readTree(created)["id"].asLong()
    }

    private fun send(login: OidcLoginRequestPostProcessor, method: String, path: String, body: String? = null) =
        when (method) {
            "PATCH" -> mockMvc.patch(path) { with(login); with(csrf()); contentType = MediaType.APPLICATION_JSON; content = body!! }
            "PUT" -> mockMvc.put(path) { with(login); with(csrf()); contentType = MediaType.APPLICATION_JSON; content = body!! }
            else -> mockMvc.delete(path) { with(login); with(csrf()) }
        }

    @Test
    fun `the API edits, hides, plans, refuses and deletes`() {
        val alice = user()
        val id = addRepeater(alice)

        send(alice, "PATCH", "/api/pool/repeaters/$id", """{"callsign": "n0call", "colorCode": 5, "city": null}""").andExpect {
            status { isOk() }
            jsonPath("$.fields.callsign") { value("N0CALL") }
            jsonPath("$.fields.colorCode") { value(5) }
        }
        send(alice, "PATCH", "/api/pool/repeaters/$id", """{"colorCode": 16, "rxTone": "x", "mode": "FM"}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.errors.colorCode") { value("must be a number from 0 to 15") }
            jsonPath("$.errors.rxTone") { value("must be a tone such as 110.9 or D023N") }
            jsonPath("$.errors.mode") { value("is not a field you can edit") }
        }
        send(alice, "PUT", "/api/pool/repeaters/$id/plan", """[{"timeslot": 2, "network": "BrandMeister", "number": 9, "name": "Local"}]""").andExpect {
            status { isOk() }
            jsonPath("$.plan[0].number") { value(9) }
            jsonPath("$.planEdited") { value(true) }
        }
        send(alice, "PUT", "/api/pool/repeaters/$id/hidden", """{"hidden": true}""").andExpect { jsonPath("$.hidden") { value(true) } }
        mockMvc.get("/api/pool/repeaters") { with(alice) }.andReturn().response.contentAsString shouldNotContain "Hand made"
        mockMvc.get("/api/pool/repeaters?q=hand") { with(alice); param("includeHidden", "true") }

        send(user(), "PATCH", "/api/pool/repeaters/$id", """{"name": "Mine"}""").andExpect { status { isNotFound() } }
        send(user(), "DELETE", "/api/pool/repeaters/$id").andExpect { status { isNotFound() } }
        send(alice, "DELETE", "/api/pool/repeaters/$id").andExpect { status { isNoContent() } }
        mockMvc.get("/api/pool/repeaters/$id") { with(alice) }.andExpect { status { isNotFound() } }

        val channel = mockMvc.post("/api/pool/simplex") {
            with(alice)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"mhz": "146.52", "mode": "FM", "name": "Calling", "txTone": "100"}"""
        }.andExpect {
            status { isCreated() }
            jsonPath("$.fields.txTone") { value("C1000") }
        }.andReturn().response.contentAsString
        val channelId = json.readTree(channel)["id"].asLong()
        send(alice, "PATCH", "/api/pool/simplex/$channelId", """{"name": "Call"}""").andExpect { jsonPath("$.fields.name") { value("Call") } }
        send(alice, "DELETE", "/api/pool/simplex/$channelId").andExpect { status { isNoContent() } }
    }

    @Test
    fun `the repeater page saves only changed fields and shows errors in place`() {
        val alice = user()
        val id = addRepeater(alice)
        mockMvc.get("/pool/repeaters/$id") { with(alice) }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("name=\"shown.callsign\"")) }
            content { string(org.hamcrest.Matchers.containsString("added by you")) }
        }
        // In the pool list: the row opens the repeater; no plan is critical, no callsign is not.
        mockMvc.get("/pool") { with(alice); param("q", "Hand made") }.andReturn().response.contentAsString.let {
            it shouldContain "data-href=\"/pool/repeaters/$id\""
            it shouldContain "badge missing-critical"
            it shouldContain "badge missing-note"
        }

        val saved = mockMvc.post("/pool/repeaters/$id/edit") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("f.callsign", "n0web")
            param("shown.callsign", "")
            param("f.name", "Hand made")
            param("shown.name", "Hand made")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        saved shouldContain "value=\"N0WEB\""
        saved shouldContain "Saved"

        val refused = mockMvc.post("/pool/repeaters/$id/edit") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("f.colorCode", "99")
            param("shown.colorCode", "1")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        refused shouldContain "Color code must be a number from 0 to 15"
        refused shouldContain "value=\"99\""

        val planned = mockMvc.post("/pool/repeaters/$id/plan/add") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("plan.timeslot", "1")
            param("plan.network", "BrandMeister")
            param("plan.number", "91")
            param("plan.name", "Worldwide")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        planned shouldContain "Added Worldwide on TS1"
        planned shouldContain "id=\"repeater-plan\""

        mockMvc.post("/pool/repeaters/$id/plan/add") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("plan.timeslot", "1")
            param("plan.network", "BrandMeister")
            param("plan.number", "91")
        }.andReturn().response.contentAsString shouldContain "Number is already on timeslot 1"

        mockMvc.get("/pool") { with(alice) }.andReturn().response.contentAsString.let {
            it shouldContain "N0WEB"
            it shouldContain "Add repeater"
        }
        mockMvc.get("/pool/repeaters/$id") { with(user()) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `records are added by hand through the forms`() {
        val alice = user()
        mockMvc.get("/pool/repeaters/new") { with(alice) }.andExpect { status { isOk() } }
        mockMvc.post("/pool/repeaters") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("f.rxMhz", "")
            param("f.mode", "DMR")
            param("f.name", "Form made")
        }.andReturn().response.contentAsString.let {
            it shouldContain "Radio receives is required"
            it shouldContain "value=\"Form made\""
        }
        val response = mockMvc.post("/pool/repeaters") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("f.rxMhz", "449.125")
            param("f.txMhz", "444.125")
            param("f.mode", "FM")
            param("f.name", "Form made")
            param("f.txTone", "110.9")
        }.andExpect { status { isOk() } }.andReturn().response
        val location = response.getHeader("HX-Redirect")!!
        location shouldContain "/pool/repeaters/"
        mockMvc.get(location) { with(alice) }.andReturn().response.contentAsString shouldContain "value=\"110.9\""

        mockMvc.get("/pool/simplex/new") { with(alice) }.andExpect { status { isOk() } }
        val simplex = mockMvc.post("/pool/simplex") {
            with(alice)
            with(csrf())
            param("f.mhz", "146.52")
            param("f.mode", "FM")
            param("f.name", "Calling")
        }.andExpect { status { is3xxRedirection() } }.andReturn().response.redirectedUrl!!
        mockMvc.get(simplex) { with(alice) }.andReturn().response.contentAsString shouldContain "id=\"simplex-edit\""
        // Both pool tables carry the legend for missing data.
        mockMvc.get("/pool") { with(alice) }.andReturn().response.contentAsString
            .split("needed for a codeplug").size shouldBe 3

        val hide = mockMvc.post("$simplex/hide") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("hidden", "true")
        }.andReturn().response
        hide.getHeader("HX-Redirect") shouldBe simplex
        mockMvc.get(simplex) { with(alice) }.andReturn().response.contentAsString shouldContain "Hidden: it stays out of your pool"
    }
}
