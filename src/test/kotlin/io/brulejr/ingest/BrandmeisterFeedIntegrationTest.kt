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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.util.UUID
import kotlin.random.Random

/** The BrandMeister talkgroup feed end to end, against a recorded-style answer (step 3c). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class BrandmeisterFeedIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val jdbc: JdbcClient,
) {
    private val admin = TestLogins.admin("admin-${UUID.randomUUID()}")
    private val tag = UUID.randomUUID().toString().take(8)

    /** Talkgroup numbers no other test uses. */
    private val first = Random.nextInt(9_000_000, 9_900_000)

    private fun createSource(): Long {
        val body = mockMvc.post("/api/sources") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "BrandMeister $tag", "pluginId": "source-brandmeister-talkgroups", "schedule": ""}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        return json.readTree(body)["id"].asLong()
    }

    private fun run(id: Long): JsonNode {
        val before = runs(id).size
        mockMvc.post("/api/sources/$id/runs") { with(admin); with(csrf()) }.andExpect { status { isAccepted() } }
        repeat(150) {
            val finished = runs(id).filter { it["status"].asString() != "RUNNING" }
            if (finished.size > before) return finished.first()
            Thread.sleep(100)
        }
        error("the BrandMeister run did not finish")
    }

    private fun runs(id: Long): List<JsonNode> =
        json.readTree(mockMvc.get("/api/sources/$id/runs") { with(admin) }.andReturn().response.contentAsString).toList()

    private fun talkgroups(): List<Pair<Int, String?>> =
        jdbc.sql("SELECT number, name FROM talkgroup WHERE owner_id IS NULL AND network = 'BrandMeister' AND number BETWEEN :a AND :b ORDER BY number")
            .param("a", first).param("b", first + 2).query { rs, _ -> rs.getInt("number") to rs.getString("name") }.list()

    @Test
    fun `a run stores every talkgroup, and a re-run updates names without duplicates`() {
        answer = """{"$first": "Alpha $tag", "${first + 1}": "Bravo $tag", "${first + 2}": ""}"""
        val id = createSource()

        val run = run(id)

        run["status"].asString() shouldBe "SUCCEEDED"
        run["counts"]["talkgroups"].asInt() shouldBe 3
        talkgroups() shouldBe listOf(first to "Alpha $tag", first + 1 to "Bravo $tag", first + 2 to null)

        answer = """{"$first": "Alpha renamed $tag", "${first + 1}": "Bravo $tag", "${first + 2}": "Charlie $tag"}"""
        run(id)["status"].asString() shouldBe "SUCCEEDED"

        talkgroups() shouldBe listOf(first to "Alpha renamed $tag", first + 1 to "Bravo $tag", first + 2 to "Charlie $tag")

        val page = mockMvc.get("/sources/$id") { with(admin) }.andReturn().response.contentAsString
        page shouldContain "https://brandmeister.network/"
        page shouldContain "Run now"
        mockMvc.delete("/api/sources/$id") { with(admin); with(csrf()) }.andExpect { status { isNoContent() } }
    }

    companion object {
        @Volatile
        private var answer = "{}"

        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v2/talkgroup") { exchange ->
                val body = answer.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun brandmeisterUrl(registry: DynamicPropertyRegistry) {
            registry.add("dmr.plugins.source-brandmeister-talkgroups.url") { "http://127.0.0.1:${server.address.port}/v2/talkgroup" }
        }

        @JvmStatic
        @AfterAll
        fun stop() = server.stop(0)
    }
}
