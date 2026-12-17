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

package io.brulejr.web

import io.brulejr.TestcontainersConfiguration
import io.brulejr.security.TestLogins
import io.kotest.matchers.shouldNotBe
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

/** Step 1c: the console frame on every page, and how htmx requests are answered (ADR-0020). Made-up callsigns only. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class ConsolePagesIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,city,country,network,talkgroups\n"

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("console-${UUID.randomUUID()}")

    /** A source of the user's own with one repeater lacking a callsign; returns the source and repeater ids. */
    private fun sourceWithRepeater(login: OidcLoginRequestPostProcessor, tag: String): Pair<Long, Long> {
        val created = mockMvc.post("/api/sources") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Console $tag", "pluginId": "source-csv-import"}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        val sourceId = json.readTree(created)["id"].asLong()
        mockMvc.multipart("/api/sources/$sourceId/uploads") {
            file(MockMultipartFile("file", "console.csv", "text/csv", (header + "repeater,Hill $tag,,442.100,447.100,DMR,1,Testville,US,,\n").toByteArray()))
            with(login)
            with(csrf())
        }.andExpect { status { isCreated() } }
        val rows = mockMvc.get("/api/pool/repeaters") { with(login); param("q", tag) }.andReturn().response.contentAsString
        return sourceId to json.readTree(rows)["rows"][0]["id"].asLong()
    }

    @Test
    fun `every page renders in the console frame for an operator, the dashboard included`() {
        val alice = user()
        val (sourceId, repeaterId) = sourceWithRepeater(alice, UUID.randomUUID().toString().take(8))

        for (path in listOf("/", "/pool", "/pool/repeaters/$repeaterId", "/sources", "/sources/$sourceId", "/profile")) {
            val page = mockMvc.get(path) { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
            page shouldContain "class=\"console-sidebar"
            page shouldContain "/assets/console.js"
            page shouldContain "name=\"csrf-token\""
        }
    }

    @Test
    fun `the sidebar shows the application version from the build info`() {
        val version = AppVersion.current
        version shouldNotBe null
        val page = mockMvc.get("/") { with(user()) }.andReturn().response.contentAsString
        page shouldContain "class=\"d-block console-version\" title=\"Application version\">v$version</span>"
    }

    @Test
    fun `no page lets htmx swap an error response into it`() {
        val page = mockMvc.get("/pool") { with(user()) }.andReturn().response.contentAsString
        page shouldContain """<meta name="htmx-config" content='{"noSwap": [204, 304, "4xx", "5xx"]}'>"""
        page shouldContain """hx-boost:inherited="true""""
    }

    @Test
    fun `the dashboard counts the pool and asks for a missing profile`() {
        val alice = user()
        sourceWithRepeater(alice, UUID.randomUUID().toString().take(8))

        val dashboard = mockMvc.get("/") { with(alice) }.andReturn().response.contentAsString
        dashboard shouldContain "Your profile has no callsign or DMR ID yet"
        dashboard shouldContain "Without callsign"
        dashboard shouldContain "Console "
        dashboard shouldContain "CSV import"
    }

    @Test
    fun `admins see the system links, operators do not`() {
        mockMvc.get("/") { with(user()) }.andReturn().response.contentAsString shouldNotContain "/actuator/health"
        mockMvc.get("/") { with(TestLogins.admin()) }.andReturn().response.contentAsString shouldContain "/actuator/health"
    }

    @Test
    fun `an htmx upload answers with the runs and the outcome as a toast`() {
        val alice = user()
        val (sourceId, _) = sourceWithRepeater(alice, UUID.randomUUID().toString().take(8))

        val response = mockMvc.multipart("/sources/$sourceId/uploads") {
            file(MockMultipartFile("file", "again.csv", "text/csv", (header + "repeater,Hill again,N0CALL,442.100,447.100,DMR,1,,,,\n").toByteArray()))
            with(alice)
            with(csrf())
            header("HX-Request", "true")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        response shouldContain "id=\"runs\""
        response shouldContain "hx-swap-oob=\"beforeend:#toasts\""
        response shouldContain "Imported 1 repeaters"
        response shouldNotContain "console-sidebar"
    }

    @Test
    fun `an htmx request without a session is sent to the login as a whole page`() {
        mockMvc.get("/pool/results") { header("HX-Request", "true") }.andExpect {
            status { isUnauthorized() }
            header { string("HX-Redirect", "/oauth2/authorization/authelia") }
        }
    }

    @Test
    fun `a post with a stale CSRF token is marked as such`() {
        mockMvc.post("/profile") {
            with(user())
            with(csrf().useInvalidToken())
            header("HX-Request", "true")
            param("callsign", "N0CALL")
        }.andExpect {
            status { isForbidden() }
            header { string("X-Dmr-Denied", "csrf") }
        }
    }
}
