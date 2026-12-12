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

/** The RadioID repeater feed with the BrandMeister talkgroup feed, end to end (step 3d). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class RadioidFeedIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val jdbc: JdbcClient,
) {
    private val admin = TestLogins.admin("admin-${UUID.randomUUID()}")
    private val tag = UUID.randomUUID().toString().take(8)

    /** Talkgroup numbers and a frequency no other test uses. */
    private val alpha = Random.nextInt(9_000_000, 9_900_000)
    private val bravo = alpha + 1
    private val rxKhz = 430_000 + Random.nextInt(0, 9_000)

    private fun createSource(pluginId: String, params: String = "{}"): Long {
        val body = mockMvc.post("/api/sources") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "$pluginId $tag", "pluginId": "$pluginId", "schedule": "", "params": $params}"""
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
        error("run of source $id did not finish")
    }

    private fun runs(id: Long): List<JsonNode> =
        json.readTree(mockMvc.get("/api/sources/$id/runs") { with(admin) }.andReturn().response.contentAsString).toList()

    @Test
    fun `RadioID's static plans join BrandMeister's talkgroups by number, whichever feed runs first`() {
        repeaters = """
            {"rptrs": [
             {"id": 9200001, "callsign": "N0CALL", "city": "Sampleton $tag", "state": "Vermont", "country": "United States",
              "frequency": "${rxKhz / 1000}.${"%03d".format(rxKhz % 1000)}00", "color_code": 4, "offset": "+5.000",
              "ipsc_network": "BM", "status": "ACTIVE", "trustee": ["N0CALL"], "ts_linked": "TS1 TS2",
              "talkgroups": [{"talkgroup": $alpha, "description": "", "timeslot": 1}, {"talkgroup": $bravo, "description": "", "timeslot": 2}]},
             {"id": 9200002, "callsign": "VE0CALL", "city": "Riverside $tag", "state": "Ontario", "country": "Canada",
              "frequency": "443.50000", "color_code": 1, "offset": "+5.000", "ipsc_network": "BM", "status": "ACTIVE", "talkgroups": []}
            ]}
        """
        talkgroups = """{"$alpha": "Alpha $tag", "$bravo": "Bravo $tag"}"""
        val radioid = createSource("source-radioid-repeaters", """{"countries": "US"}""")
        val brandmeister = createSource("source-brandmeister-talkgroups")

        val repeaterRun = run(radioid)
        repeaterRun["status"].asString() shouldBe "SUCCEEDED"
        repeaterRun["counts"]["repeaters"].asInt() shouldBe 1
        run(brandmeister)["status"].asString() shouldBe "SUCCEEDED"

        val row = jdbc.sql(
            """
            SELECT r.id, r.name, r.region, r.country, r.network, r.rx_hz, r.tx_hz, r.color_code
            FROM repeater r JOIN repeater_provenance p ON p.repeater_id = r.id WHERE p.source_id = :s
            """,
        ).param("s", radioid).query().singleRow()
        row["name"] shouldBe "Sampleton $tag UHF DMR"
        row["region"] shouldBe "US-VT"
        row["country"] shouldBe "US"
        row["network"] shouldBe "BrandMeister"
        row["tx_hz"] shouldBe (row["rx_hz"] as Long) + 5_000_000L
        val plan = jdbc.sql(
            """
            SELECT t.number, t.name, a.timeslot FROM talkgroup_assignment a JOIN talkgroup t ON t.id = a.talkgroup_id
            WHERE a.repeater_id = :r ORDER BY a.timeslot
            """,
        ).param("r", row["id"]).query { rs, _ -> Triple(rs.getInt(1), rs.getString(2), rs.getInt(3)) }.list()
        plan shouldBe listOf(Triple(alpha, "Alpha $tag", 1), Triple(bravo, "Bravo $tag", 2))
        jdbc.sql("SELECT count(*) FROM talkgroup WHERE owner_id IS NULL AND number IN (:a, :b)")
            .param("a", alpha).param("b", bravo).query(Long::class.java).single() shouldBe 2L

        val page = mockMvc.get("/sources/$radioid") { with(admin) }.andReturn().response.contentAsString
        page shouldContain "https://radioid.net/"
        listOf(radioid, brandmeister).forEach { mockMvc.delete("/api/sources/$it") { with(admin); with(csrf()) } }
    }

    companion object {
        @Volatile
        private var repeaters = """{"rptrs": []}"""

        @Volatile
        private var talkgroups = "{}"

        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            fun serve(path: String, body: () -> String) = createContext(path) { exchange ->
                val bytes = body().toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            serve("/rptrs.json") { repeaters }
            serve("/v2/talkgroup") { talkgroups }
            start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun feedUrls(registry: DynamicPropertyRegistry) {
            registry.add("dmr.plugins.source-radioid-repeaters.url") { "http://127.0.0.1:${server.address.port}/rptrs.json" }
            registry.add("dmr.plugins.source-brandmeister-talkgroups.url") { "http://127.0.0.1:${server.address.port}/v2/talkgroup" }
        }

        @JvmStatic
        @AfterAll
        fun stop() = server.stop(0)
    }
}
