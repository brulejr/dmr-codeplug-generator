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

package io.brulejr.admin

import io.brulejr.TestcontainersConfiguration
import io.brulejr.generation.GenerationService
import io.brulejr.ingest.TestFeedConfiguration
import io.brulejr.ingest.TestFeedPlugin
import io.brulejr.security.TestLogins
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.time.Instant
import java.util.UUID

/** Step 6a: the admin Users, Schedules and Retention pages and their API (ADR-0035, ADR-0036). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, TestFeedConfiguration::class)
class AdminIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val generationService: GenerationService,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val admin = TestLogins.admin("admin-$tag")
    private val operator = TestLogins.operator("operator-$tag")
    private val sources = mutableListOf<Long>()

    @AfterEach
    fun cleanUp() {
        sources.forEach { mockMvc.delete("/api/sources/$it") { with(admin); with(csrf()) } }
    }

    @Test
    fun `operators get 403 on every admin page and endpoint`() {
        listOf("/admin", "/admin/users", "/admin/schedules", "/admin/retention", "/api/admin/users", "/api/admin/schedules", "/api/admin/retention")
            .forEach { path -> mockMvc.get(path) { with(operator) }.andExpect { status { isForbidden() } } }
    }

    @Test
    fun `operators see no Admin section and admins do`() {
        val operatorPage = mockMvc.get("/") { with(operator) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        operatorPage shouldNotContain "/admin/users"

        val adminPage = mockMvc.get("/") { with(admin) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        adminPage shouldContain "/admin/users"
        adminPage shouldContain "/admin/schedules"
        adminPage shouldContain "/admin/retention"
    }

    @Test
    fun `the Users page lists every account with its role and what it owns`() {
        mockMvc.get("/") { with(admin) }
        mockMvc.post("/profile") {
            with(operator)
            with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "1234567")
        }
        sources += importSource(operator, "Import $tag")

        val users = json.readTree(mockMvc.get("/api/admin/users") { with(admin) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)
        val all = (0 until users.size()).map { users[it] }
        val mine = all.single { it["username"].asString() == "user-operator-$tag" }
        mine["callsign"].asString() shouldBe "N0CALL"
        mine["dmrId"].asInt() shouldBe 1234567
        mine["admin"].asBoolean() shouldBe false
        mine["imports"].asLong() shouldBe 1
        mine["recipes"].asLong() shouldBe 0
        mine["generations"].asLong() shouldBe 0
        all.single { it["username"].asString() == "user-admin-$tag" }["admin"].asBoolean() shouldBe true

        val page = mockMvc.get("/admin/users") { with(admin) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "user-operator-$tag"
        page shouldContain "N0CALL"
    }

    @Test
    fun `the Schedules page lists the shared sources with their next run`() {
        val body = mockMvc.post("/api/sources") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Feed $tag", "pluginId": "${TestFeedPlugin.ID}", "params": {"url": "http://127.0.0.1:9/feed.csv"}, "schedule": "0 0 6 * * *"}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        val id = json.readTree(body)["id"].asLong()
        sources += id
        sources += importSource(operator, "Private $tag")

        val schedules = json.readTree(mockMvc.get("/api/admin/schedules") { with(admin) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)
        val all = (0 until schedules.size()).map { schedules[it] }
        val feed = all.single { it["sourceId"].asLong() == id }
        feed["schedule"].asString() shouldBe "0 0 6 * * *"
        feed["pluginName"].asString() shouldNotBe ""
        val next = Instant.parse(feed["nextRun"].asString())
        (next.isAfter(Instant.now())) shouldBe true
        all.map { it["name"].asString() }.contains("Private $tag") shouldBe false

        val page = mockMvc.get("/admin/schedules") { with(admin) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "Feed $tag"
        page shouldContain "0 0 6 * * *"
    }

    @Test
    fun `the Retention page shows the period, the ZIPs on the volume and the last purge`() {
        val dir = generationService.datafill().artifactDir.resolve("admin-test-$tag")
        Files.createDirectories(dir)
        val zip = dir.resolve("made-up.zip")
        Files.write(zip, ByteArray(2048))
        try {
            generationService.purge()

            val retention = json.readTree(mockMvc.get("/api/admin/retention") { with(admin) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)
            retention["retention"].asString() shouldBe "PT168H"
            retention["usage"]["zips"].asInt().toLong() shouldBeGreaterThanOrEqual 1
            retention["usage"]["bytes"].asLong() shouldBeGreaterThanOrEqual 2048
            retention["lastPurge"]["at"].asString() shouldNotBe ""
            Instant.parse(retention["nextPurge"].asString()).isAfter(Instant.now()) shouldBe true

            val page = mockMvc.get("/admin/retention") { with(admin) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
            page shouldContain "7 days"
            page shouldContain "on the volume"
            page shouldNotContain "not since the application started"
        } finally {
            Files.deleteIfExists(zip)
            Files.deleteIfExists(dir)
        }
    }

    private fun importSource(login: org.springframework.test.web.servlet.request.RequestPostProcessor, name: String): Long {
        val body = mockMvc.post("/api/sources") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "$name", "pluginId": "source-csv-import"}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        return json.readTree(body)["id"].asLong()
    }
}
