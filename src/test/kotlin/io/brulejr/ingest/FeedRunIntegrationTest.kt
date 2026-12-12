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

package io.brulejr.ingest

import com.sun.net.httpserver.HttpServer
import io.brulejr.TestcontainersConfiguration
import io.brulejr.security.TestLogins
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Shared feeds (ADR-0026): runs through SourceHttp, schedules, re-runs, and who may do what. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, TestFeedConfiguration::class)
class FeedRunIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val jdbc: JdbcClient,
) {
    private val admin = TestLogins.admin("admin-${UUID.randomUUID()}")
    private val tag = UUID.randomUUID().toString().take(8)

    /** Moves this test's frequencies away from every other test's, in whole kHz. */
    private val offsetHz = Random.nextLong(1, 3_000) * 1_000

    private val recorded = javaClass.getResource("/feeds/test-feed.csv")!!.readText()

    /** What the feed serves now: the recorded response, or some of its lines. */
    @Volatile
    private var lines: List<String> = recorded.lines().filter { it.isNotBlank() && !it.startsWith("#") }

    private val userAgents = CopyOnWriteArrayList<String>()
    private val release = CountDownLatch(1)

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/feed.csv") { exchange ->
            userAgents += exchange.requestHeaders.getFirst("User-Agent")
            val body = lines.joinToString("\n") { shifted(it) }.toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        createContext("/down") { exchange ->
            exchange.sendResponseHeaders(503, -1)
            exchange.close()
        }
        createContext("/slow") { exchange ->
            release.await(20, TimeUnit.SECONDS)
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        start()
    }

    private val created = mutableListOf<Long>()

    @AfterEach
    fun cleanUp() {
        release.countDown()
        created.forEach { id ->
            awaitIdle(id)
            mockMvc.delete("/api/sources/$id") { with(admin); with(csrf()) }
        }
        server.stop(0)
    }

    private fun shifted(line: String): String {
        val (key, callsign, rx, tx) = line.split(',')
        fun move(mhz: String) = (mhz.toBigDecimal().movePointRight(6).toLong() + offsetHz).toBigDecimal().movePointLeft(6).toPlainString()
        return "$key,$callsign,${move(rx)},${move(tx)}"
    }

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"

    private fun createFeed(path: String = "/feed.csv", schedule: String = "", login: OidcLoginRequestPostProcessor = admin): JsonNode {
        val body = mockMvc.post("/api/sources") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Feed $tag ${created.size}", "pluginId": "${TestFeedPlugin.ID}",
                "params": {"url": "${url(path)}"}, "schedule": "$schedule"}"""
        }.andReturn().response
        val node = json.readTree(node(body.contentAsString))
        if (body.status == 201) created += node["id"].asLong()
        return node
    }

    private fun node(text: String) = text.ifEmpty { "{}" }

    private fun runNow(id: Long): Int = mockMvc.post("/api/sources/$id/runs") { with(admin); with(csrf()) }.andReturn().response.status

    private fun runs(id: Long): List<JsonNode> =
        json.readTree(mockMvc.get("/api/sources/$id/runs") { with(admin) }.andReturn().response.contentAsString).toList()

    /** Waits for the source to have [count] finished runs and returns the latest. */
    private fun awaitRuns(id: Long, count: Int, timeoutMs: Long = 15_000): JsonNode {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val finished = runs(id).filter { it["status"].asString() != "RUNNING" }
            if (finished.size >= count) return finished.first()
            Thread.sleep(100)
        }
        error("source $id did not finish $count runs")
    }

    private fun awaitIdle(id: Long) {
        repeat(200) {
            if (runs(id).none { it["status"].asString() == "RUNNING" }) return
            Thread.sleep(100)
        }
    }

    private fun runToEnd(id: Long): JsonNode {
        val before = runs(id).size
        runNow(id) shouldBe 202
        return awaitRuns(id, before + 1)
    }

    private fun provenance(sourceId: Long): List<Map<String, Any?>> =
        jdbc.sql(
            """
            SELECT p.native_key, p.repeater_id, p.missed_runs, p.retired_at, r.retired_at AS repeater_retired
            FROM repeater_provenance p JOIN repeater r ON r.id = p.repeater_id WHERE p.source_id = :source ORDER BY p.native_key
            """,
        ).param("source", sourceId).query().listOfRows()

    @Test
    fun `a feed run fetches through SourceHttp with the User-Agent and merges what it reads`() {
        val source = createFeed()
        source["ownerId"].isNull shouldBe true
        source["schedule"].isNull shouldBe true

        val run = runToEnd(source["id"].asLong())

        run["status"].asString() shouldBe "SUCCEEDED"
        run["trigger"].asString() shouldBe "MANUAL"
        run["startedByName"].asString() shouldStartWith "user-admin-"
        run["counts"]["repeaters"].asInt() shouldBe 2
        userAgents.single() shouldStartWith "dmr-codeplug-generator/"
        userAgents.single() shouldContain "(+https://github.com/brulejr/dmr-codeplug-generator)"
        provenance(source["id"].asLong()).map { it["native_key"] } shouldBe listOf("k1", "k2")
        // A shared feed's repeaters are in everyone's pool, network normalized (ADR-0027).
        val network = jdbc.sql("SELECT DISTINCT network FROM repeater r JOIN repeater_provenance p ON p.repeater_id = r.id WHERE p.source_id = :s")
            .param("s", source["id"].asLong()).query(String::class.java).list()
        network shouldBe listOf("BrandMeister")
    }

    @Test
    fun `a re-run merges without duplicates and records missing from retire-after-runs runs retire`() {
        val id = createFeed()["id"].asLong()
        runToEnd(id)
        val first = provenance(id)

        val again = runToEnd(id)
        again["counts"]["repeatersNew"].asInt() shouldBe 0
        provenance(id).map { it["repeater_id"] } shouldBe first.map { it["repeater_id"] }

        lines = lines.take(1)
        repeat(2) { runToEnd(id) }
        provenance(id)[1]["missed_runs"] shouldBe 2
        provenance(id)[1]["retired_at"].shouldBeNull()

        runToEnd(id)
        val k2 = provenance(id)[1]
        k2["missed_runs"] shouldBe 3
        k2["retired_at"].shouldNotBeNull()
        k2["repeater_retired"].shouldNotBeNull()
        provenance(id)[0]["retired_at"].shouldBeNull()
    }

    @Test
    fun `a service that fails fails the run with the reason and keeps the pool`() {
        val id = createFeed("/down")["id"].asLong()

        val run = runToEnd(id)

        run["status"].asString() shouldBe "FAILED"
        run["error"].asString() shouldContain "HTTP 503"
        provenance(id) shouldBe emptyList()
    }

    @Test
    fun `a schedule starts a run, and health lists a shared feed whose scheduled run failed`() {
        val ok = createFeed(schedule = "* * * * * *")["id"].asLong()
        val down = createFeed("/down", schedule = "* * * * * *")
        val downId = down["id"].asLong()

        awaitRuns(ok, 1)["trigger"].asString() shouldBe "SCHEDULE"
        val failed = awaitRuns(downId, 1)
        failed["trigger"].asString() shouldBe "SCHEDULE"
        failed["startedByName"].isNull shouldBe true

        val health = json.readTree(mockMvc.get("/actuator/health") { with(admin) }.andReturn().response.contentAsString)
        health["components"]["ingest"]["status"].asString() shouldBe "UP"
        health["components"]["ingest"]["details"]["failedFeeds"].toList().map { it.asString() } shouldContain down["name"].asString()

        // Switching the schedule off stops the runs.
        listOf(ok, downId).forEach { id ->
            mockMvc.put("/api/sources/$id/schedule") {
                with(admin)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"schedule": "* * * * * *", "enabled": false}"""
            }.andExpect { status { isOk() } }
            awaitIdle(id)
        }
        val settled = runs(ok).size
        Thread.sleep(2_500)
        runs(ok).size shouldBe settled
    }

    @Test
    fun `a schedule is checked when saved`() {
        createFeed(schedule = "every morning")["errors"]["schedule"].asString() shouldContain "not a cron expression"
        val id = createFeed()["id"].asLong()

        val body = mockMvc.put("/api/sources/$id/schedule") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"schedule": "61 * * * * *", "enabled": true}"""
        }.andExpect { status { isBadRequest() } }.andReturn().response.contentAsString
        json.readTree(body)["errors"]["schedule"].asString() shouldContain "not a cron expression"
    }

    @Test
    fun `a new feed gets the default schedule`() {
        val body = mockMvc.post("/api/sources") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Feed $tag default", "pluginId": "${TestFeedPlugin.ID}", "params": {"url": "${url("/feed.csv")}"}}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        val source = json.readTree(body)
        created += source["id"].asLong()

        source["schedule"].asString() shouldBe "0 0 6 * * *"
    }

    @Test
    fun `a source runs once at a time`() {
        val id = createFeed("/slow")["id"].asLong()

        runNow(id) shouldBe 202
        runNow(id) shouldBe 409
        mockMvc.delete("/api/sources/$id") { with(admin); with(csrf()) }.andExpect { status { isConflict() } }

        release.countDown()
        awaitRuns(id, 1)
        runNow(id) shouldBe 202
    }

    @Test
    fun `operators cannot create, run or change shared sources, but see them`() {
        val operator = TestLogins.operator("operator-${UUID.randomUUID()}")
        createFeed(login = operator)["errors"]["pluginId"].asString() shouldContain "only admins"
        val id = createFeed()["id"].asLong()

        mockMvc.get("/api/sources/$id") { with(operator) }.andExpect { status { isOk() } }
        mockMvc.get("/api/sources/$id/runs") { with(operator) }.andExpect { status { isOk() } }
        mockMvc.post("/api/sources/$id/runs") { with(operator); with(csrf()) }.andExpect { status { isForbidden() } }
        mockMvc.put("/api/sources/$id/schedule") {
            with(operator)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"schedule": "0 0 7 * * *", "enabled": true}"""
        }.andExpect { status { isForbidden() } }
        mockMvc.put("/api/sources/$id/params") {
            with(operator)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"url": "http://example.test/"}"""
        }.andExpect { status { isForbidden() } }
        mockMvc.delete("/api/sources/$id") { with(operator); with(csrf()) }.andExpect { status { isForbidden() } }
        mockMvc.get("/sources/$id") { with(operator) }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Run now"))) }
        }
        runs(id) shouldBe emptyList()
    }

    @Test
    fun `an admin sees Run now and the schedule on a feed's page`() {
        val id = createFeed(schedule = "0 30 5 * * *")["id"].asLong()

        val page = mockMvc.get("/sources/$id") { with(admin) }.andReturn().response.contentAsString

        page shouldContain "Run now"
        page shouldContain "0 30 5 * * *"
        page shouldContain "Run on this schedule"
    }
}
