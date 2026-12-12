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

import db.migration.V7__Normalize_places
import io.brulejr.TestcontainersConfiguration
import io.brulejr.security.TestLogins
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.flywaydb.core.api.configuration.Configuration
import org.flywaydb.core.api.migration.Context
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.sql.Connection
import java.util.UUID
import javax.sql.DataSource

/** Step 3a: places and networks normalized at ingest, in edits, in filters and in old data (ADR-0027). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class PlacesIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val jdbc: JdbcClient,
    @Autowired private val dataSource: DataSource,
) {
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,region,country,network,talkgroups\n"

    private fun body(result: org.springframework.test.web.servlet.ResultActionsDsl): JsonNode = json.readTree(result.andReturn().response.contentAsString)

    private fun upload(login: OidcLoginRequestPostProcessor, csv: String) {
        val source = body(
            mockMvc.post("/api/sources") {
                with(login); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Places ${UUID.randomUUID()}", "pluginId": "source-csv-import"}"""
            },
        )["id"].asLong()
        mockMvc.multipart("/api/sources/$source/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", (header + csv).toByteArray()))
            with(login); with(csrf())
        }.andExpect { status { isCreated() } }
    }

    private fun preview(login: OidcLoginRequestPostProcessor, country: String, regions: String): Int {
        val recipe = body(
            mockMvc.post("/api/recipes") {
                with(login); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "R ${UUID.randomUUID()}", "target": "target-qdmr/qdmr-generic", "country": "$country", "regions": "$regions"}"""
            },
        )
        return body(mockMvc.get("/api/recipes/${recipe["id"].asLong()}/preview") { with(login) })["repeaters"].asInt()
    }

    @Test
    fun `VT, Vermont and US-VT select the same repeaters, and the network is normalized at ingest`() {
        val alice = TestLogins.operator()
        upload(
            alice,
            """
            repeater,Alpha,N0CALL,442.1125,447.1125,FM,,,,VT,US,BM,
            repeater,Bravo,N1CALL,443.1125,448.1125,FM,,,,Vermont,US,Brandmeister,
            repeater,Charlie,N2CALL,444.1125,449.1125,FM,,,, vermont ,US,,
            repeater,Delta,N3CALL,445.1125,440.1125,FM,,,,New Hampshire,US,,
            """.trimIndent() + "\n",
        )

        listOf("VT", "Vermont", "US-VT", "vt").forEach { preview(alice, "US", it) shouldBe 3 }
        preview(alice, "United States", "VT, NH") shouldBe 4

        val rows = body(mockMvc.get("/api/pool/repeaters") { with(alice) })["rows"].toList()
        rows.map { it["region"].asString() }.toSet() shouldBe setOf("US-VT", "US-NH")
        rows.filter { it["name"].asString() in setOf("Alpha", "Bravo") }.map { it["network"].asString() }.toSet() shouldBe setOf("BrandMeister")
        mockMvc.get("/pool") { with(alice) }.andExpect {
            content { string(org.hamcrest.Matchers.containsString("VT, US")) }
            content { string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("US-VT, US"))) }
        }
    }

    @Test
    fun `edits and recipe filters are stored normalized`() {
        val bob = TestLogins.operator()
        upload(bob, "repeater,Echo,N4CALL,446.1125,441.1125,FM,,,,,US,,\n")
        val id = body(mockMvc.get("/api/pool/repeaters") { with(bob) })["rows"][0]["id"].asLong()

        val edited = body(
            mockMvc.patch("/api/pool/repeaters/$id") {
                with(bob); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"region": "vermont", "network": "BM"}"""
            },
        )
        edited["fields"]["region"].asString() shouldBe "US-VT"
        edited["fields"]["network"].asString() shouldBe "BrandMeister"
        body(
            mockMvc.patch("/api/pool/repeaters/$id") {
                with(bob); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"country": "Canada", "region": "Quebec"}"""
            },
        )["fields"]["region"].asString() shouldBe "CA-QC"

        val recipe = body(
            mockMvc.post("/api/recipes") {
                with(bob); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Normalized", "target": "target-qdmr/qdmr-generic", "country": "united states", "regions": "Vermont, nh",
                    "contactsEnabled": true, "contactCountries": "USA", "contactRegions": "VT"}"""
            },
        )
        recipe["spec"]["selection"]["country"].asString() shouldBe "US"
        recipe["spec"]["selection"]["regions"].toList().map { it.asString() } shouldContainExactly listOf("US-VT", "US-NH")
        recipe["spec"]["contacts"]["countries"].toList().map { it.asString() } shouldContainExactly listOf("US")
        recipe["spec"]["contacts"]["regions"].toList().map { it.asString() } shouldContainExactly listOf("US-VT")
        body(
            mockMvc.post("/api/recipes") {
                with(bob); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Nowhere", "target": "target-qdmr/qdmr-generic", "country": "Atlantis"}"""
            },
        )["errors"]["country"].asString().contains("country code") shouldBe true
    }

    @Test
    fun `the migration normalizes rows stored before normalization`() {
        val subject = "migration-${UUID.randomUUID()}"
        val login = TestLogins.operator(subject)
        mockMvc.get("/api/pool/repeaters") { with(login) }
        val owner = jdbc.sql("SELECT id FROM account WHERE oidc_subject = :s").param("s", subject).query(Long::class.java).single()
        val source = jdbc.sql("INSERT INTO source (plugin_id, name, owner_id, created_at) VALUES ('source-csv-import', 'Old', :o, now()) RETURNING id")
            .param("o", owner).query(Long::class.java).single()
        val run = jdbc.sql("INSERT INTO source_run (source_id, trigger, status, started_at) VALUES (:s, 'UPLOAD', 'SUCCEEDED', now()) RETURNING id")
            .param("s", source).query(Long::class.java).single()
        val repeater = jdbc.sql(
            """INSERT INTO repeater (owner_id, callsign, name, rx_hz, tx_hz, mode, region, country, network, status, updated_at)
               VALUES (:o, 'N5CALL', 'Old', 447000000, 442000000, 'DMR', 'Vermont', 'US', 'BM', 'UNKNOWN', now()) RETURNING id""",
        ).param("o", owner).query(Long::class.java).single()
        jdbc.sql(
            """INSERT INTO repeater_provenance (source_id, native_key, repeater_id, last_run_id, fields, last_seen_at)
               VALUES (:s, 'old', :r, :run, '{"callsign":"N5CALL","name":"Old","rxHz":447000000,"txHz":442000000,"mode":"DMR",
               "region":"Vermont","country":"US","network":"Brandmeister","status":"UNKNOWN"}'::jsonb, now())""",
        ).param("s", source).param("r", repeater).param("run", run).update()
        val bm = jdbc.sql("INSERT INTO talkgroup (owner_id, network, number, name) VALUES (:o, 'BM', 91, 'Worldwide') RETURNING id")
            .param("o", owner).query(Long::class.java).single()
        val brandmeister = jdbc.sql("INSERT INTO talkgroup (owner_id, network, number) VALUES (:o, 'BrandMeister', 91) RETURNING id")
            .param("o", owner).query(Long::class.java).single()
        jdbc.sql("INSERT INTO talkgroup_assignment (repeater_id, talkgroup_id, timeslot, source_id, kind, last_run_id) VALUES (:r, :t, 1, :s, 'STATIC', :run)")
            .param("r", repeater).param("t", bm).param("s", source).param("run", run).update()
        jdbc.sql("INSERT INTO repeater_edit (account_id, repeater_id, fields, plan_edited, updated_at) VALUES (:o, :r, '{\"region\": \"vermont\", \"network\": \"bm\"}'::jsonb, true, now())")
            .param("o", owner).param("r", repeater).update()
        jdbc.sql("INSERT INTO repeater_plan_edit (account_id, repeater_id, talkgroup_id, timeslot) VALUES (:o, :r, :t, 2)")
            .param("o", owner).param("r", repeater).param("t", bm).update()
        val recipe = jdbc.sql(
            """INSERT INTO recipe (owner_id, name, target_plugin_id, device_profile_id, spec, spec_version, created_at, updated_at)
               VALUES (:o, 'Old', 'target-qdmr', 'qdmr-generic',
               '{"selection":{"country":"United States","regions":["Vermont","nh"]},"contacts":{"enabled":true,"countries":["United States"],"regions":["Vermont"]}}'::jsonb,
               1, now(), now()) RETURNING id""",
        ).param("o", owner).query(Long::class.java).single()

        dataSource.connection.use { connection -> V7__Normalize_places().migrate(context(connection)) }

        jdbc.sql("SELECT region || '|' || network FROM repeater WHERE id = :r").param("r", repeater).query(String::class.java).single() shouldBe "US-VT|BrandMeister"
        jdbc.sql("SELECT (fields->>'region') || '|' || (fields->>'network') FROM repeater_provenance WHERE source_id = :s")
            .param("s", source).query(String::class.java).single() shouldBe "US-VT|BrandMeister"
        jdbc.sql("SELECT (fields->>'region') || '|' || (fields->>'network') FROM repeater_edit WHERE repeater_id = :r")
            .param("r", repeater).query(String::class.java).single() shouldBe "US-VT|BrandMeister"
        val talkgroups = jdbc.sql("SELECT id, network, name FROM talkgroup WHERE owner_id = :o").param("o", owner)
            .query { rs, _ -> Triple(rs.getLong(1), rs.getString(2), rs.getString(3)) }.list()
        // The row already spelled right is kept; the other's name and plans move to it.
        talkgroups shouldContainExactly listOf(Triple(brandmeister, "BrandMeister", "Worldwide"))
        jdbc.sql("SELECT talkgroup_id FROM talkgroup_assignment WHERE repeater_id = :r").param("r", repeater).query(Long::class.java).list() shouldContainExactly listOf(brandmeister)
        jdbc.sql("SELECT talkgroup_id FROM repeater_plan_edit WHERE repeater_id = :r").param("r", repeater).query(Long::class.java).list() shouldContainExactly listOf(brandmeister)
        val spec = json.readTree(jdbc.sql("SELECT spec::text FROM recipe WHERE id = :id").param("id", recipe).query(String::class.java).single())
        spec["selection"]["country"].asString() shouldBe "US"
        spec["selection"]["regions"].toList().map { it.asString() } shouldContainExactlyInAnyOrder listOf("US-VT", "US-NH")
        spec["contacts"]["countries"].toList().map { it.asString() } shouldContainExactly listOf("US")
        spec["contacts"]["regions"].toList().map { it.asString() } shouldContainExactly listOf("US-VT")
    }

    private fun context(connection: Connection) = object : Context {
        override fun getConfiguration(): Configuration = throw UnsupportedOperationException()
        override fun getConnection(): Connection = connection
    }
}
