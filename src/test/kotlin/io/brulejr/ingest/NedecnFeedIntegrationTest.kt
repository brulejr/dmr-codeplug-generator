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
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** The NEDECN scraper end to end (step 7a, ADR-0040), against made-up pages served locally. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class NedecnFeedIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val jdbc: JdbcClient,
) {
    private val admin = TestLogins.admin("admin-${UUID.randomUUID()}")
    private val tag = UUID.randomUUID().toString().take(8)

    /** A frequency and talkgroups no other test uses. */
    private val rxKhz = 440_000 + Random.nextInt(0, 9_000)
    private val alpha = Random.nextInt(9_000_000, 9_900_000)
    private val bravo = alpha + 1

    private val pageLink = "/home/repeaters/vermont-repeaters/sampleton-n0call/"
    private val frequency = "${rxKhz / 1000}.${"%03d".format(rxKhz % 1000)}"

    private fun index() = """
        <html><body><nav><a href="$pageLink">Sampleton – N0CALL</a></nav>
        <article><h2>Vermont Repeaters</h2><table>
        <tr><td>Call Sign</td><td>Location</td><td>State</td><td>Frequency</td><td>Color Code</td><td>Digital ID</td><td>Network</td></tr>
        <tr><td>N0CALL</td><td>Sampleton $tag</td><td>VT</td><td>$frequency-</td><td>4</td><td></td><td>NEDECN</td></tr>
        </table></article></body></html>
    """

    private fun page() = """
        <html><body><article><p>Callsign: N0CALL<br>Frequency: ${frequency}00<br>Offset: -5.000<br>ColorCode: 4</p>
        <p>Time Slot #1 – Group Call $alpha = Alpha $tag<br>Time Slot #2 – Group Call $bravo = Bravo $tag*</p>
        <p>Trustee: Pat Example<br>Email: trustee@example.invalid</p></article></body></html>
    """

    @Test
    fun `a NEDECN feed starts weekly, reads repeaters with their plans, and a changed site fails without losing them`() {
        pages["/robots.txt"] = "User-agent: *\nDisallow: /wp-admin/\n"
        pages["/home/repeaters/"] = index()
        pages[pageLink] = page()
        val created = json.readTree(
            mockMvc.post("/api/sources") {
                with(admin); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "NEDECN $tag", "pluginId": "source-nedecn", "params": {"pause": 1}}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )
        created["schedule"].asString() shouldBe "0 30 4 * * SUN"
        val id = created["id"].asLong()

        run(id)["status"].asString() shouldBe "SUCCEEDED"
        val row = jdbc.sql(
            """
            SELECT r.id, r.name, r.network, r.rx_hz, r.tx_hz, r.color_code
            FROM repeater r JOIN repeater_provenance p ON p.repeater_id = r.id WHERE p.source_id = :s
            """,
        ).param("s", id).query().singleRow()
        row["name"] shouldBe "Sampleton $tag UHF DMR"
        row["network"] shouldBe "NEDECN"
        row["tx_hz"] shouldBe (row["rx_hz"] as Long) - 5_000_000L
        val plan = jdbc.sql(
            """
            SELECT t.number, t.name, a.timeslot, a.kind FROM talkgroup_assignment a JOIN talkgroup t ON t.id = a.talkgroup_id
            WHERE a.repeater_id = :r ORDER BY a.timeslot
            """,
        ).param("r", row["id"]).query { rs, _ -> listOf(rs.getInt(1), rs.getString(2), rs.getInt(3), rs.getString(4)) }.list()
        plan shouldBe listOf(listOf(alpha, "Alpha $tag", 1, "STATIC"), listOf(bravo, "Bravo $tag", 2, "DYNAMIC"))
        jdbc.sql("SELECT count(*) FROM repeater_provenance WHERE source_id = :s AND fields::text LIKE '%trustee%'")
            .param("s", id).query(Long::class.java).single() shouldBe 0L
        mockMvc.get("/sources/$id") { with(admin) }.andReturn().response.contentAsString shouldContain "https://nedecn.org/"

        pages["/home/repeaters/"] = "<html><body><article><ul><li>Redesigned</li></ul></article></body></html>"
        val failed = run(id)
        failed["status"].asString() shouldBe "FAILED"
        failed["error"].asString() shouldContain "no repeater table"
        jdbc.sql(
            """
            SELECT count(*) FROM repeater_provenance p JOIN repeater r ON r.id = p.repeater_id
            WHERE p.source_id = :s AND p.retired_at IS NULL AND p.missed_runs = 0 AND r.retired_at IS NULL
            """,
        ).param("s", id).query(Long::class.java).single() shouldBe 1L

        mockMvc.delete("/api/sources/$id") { with(admin); with(csrf()) }
    }

    private fun run(id: Long): JsonNode {
        val before = runs(id).size
        mockMvc.post("/api/sources/$id/runs") { with(admin); with(csrf()) }.andExpect { status { isAccepted() } }
        repeat(200) {
            val finished = runs(id).filter { it["status"].asString() != "RUNNING" }
            if (finished.size > before) return finished.first()
            Thread.sleep(100)
        }
        error("run of source $id did not finish")
    }

    private fun runs(id: Long): List<JsonNode> =
        json.readTree(mockMvc.get("/api/sources/$id/runs") { with(admin) }.andReturn().response.contentAsString).toList()

    companion object {
        private val pages = ConcurrentHashMap<String, String>()

        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val body = pages[exchange.requestURI.path]?.toByteArray()
                if (body == null) {
                    exchange.sendResponseHeaders(404, -1)
                    exchange.close()
                } else {
                    exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                    exchange.sendResponseHeaders(200, body.size.toLong())
                    exchange.responseBody.use { it.write(body) }
                }
            }
            start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun site(registry: DynamicPropertyRegistry) {
            registry.add("dmr.plugins.source-nedecn.site") { "http://127.0.0.1:${server.address.port}" }
        }

        @JvmStatic
        @AfterAll
        fun stop() = server.stop(0)
    }
}
