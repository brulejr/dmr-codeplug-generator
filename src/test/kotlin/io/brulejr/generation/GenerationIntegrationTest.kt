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

package io.brulejr.generation

import io.brulejr.TestcontainersConfiguration
import io.brulejr.security.TestLogins
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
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
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.zip.ZipInputStream

/** Step 1g: a CSV goes in, a recipe selects from it, and a ZIP with the qdmr YAML and the report comes out. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class GenerationIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val jdbc: JdbcClient,
    @Autowired private val generationService: GenerationService,
) {
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,region,country,network,talkgroups\n"

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}")

    private fun profile(login: OidcLoginRequestPostProcessor) {
        mockMvc.post("/profile") {
            with(login)
            with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "1234567")
        }
    }

    private fun source(login: OidcLoginRequestPostProcessor, csv: String): Long {
        val body = mockMvc.post("/api/sources") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Made up ${UUID.randomUUID()}", "pluginId": "source-csv-import"}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        val id = json.readTree(body)["id"].asLong()
        mockMvc.multipart("/api/sources/$id/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", (header + csv).toByteArray()))
            with(login)
            with(csrf())
        }.andExpect { status { isCreated() } }
        return id
    }

    private fun recipe(login: OidcLoginRequestPostProcessor, body: String): JsonNode =
        json.readTree(
            mockMvc.post("/api/recipes") {
                with(login)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = body
            }.andReturn().response.contentAsString,
        )

    private fun start(login: OidcLoginRequestPostProcessor, recipeId: Long): Long {
        val body = mockMvc.post("/api/recipes/$recipeId/generations") { with(login); with(csrf()) }
            .andExpect { status { isAccepted() } }.andReturn().response.contentAsString
        return json.readTree(body)[0]["id"].asLong()
    }

    private fun awaitFinished(login: OidcLoginRequestPostProcessor, runId: Long): JsonNode {
        repeat(100) {
            val run = json.readTree(mockMvc.get("/api/generations/$runId") { with(login) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) return run
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }

    private fun unzip(bytes: ByteArray): Map<String, String> = buildMap {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.forEach { put(it.name, zip.readAllBytes().toString(Charsets.UTF_8)) }
        }
    }

    @Test
    fun `a CSV in gives a ZIP with the qdmr YAML and the report out`() {
        val alice = user()
        profile(alice)
        val tag = UUID.randomUUID().toString().take(8)
        val sourceId = source(
            alice,
            """
            repeater,Hill $tag,N0CALL,442.1125,447.1125,DMR,1,,,VT,US,BrandMeister,TS1:91;TS2:3100
            repeater,Valley $tag,N1CALL,146.940,146.340,FM,,100.0,100.0,vt ,US,,
            repeater,Lake $tag,N2CALL,443.450,448.450,MIXED,3,,,NH,US,BrandMeister,TS2:3133
            repeater,Bare $tag,N3CALL,444.100,449.100,DMR,2,,,VT,US,BrandMeister,
            simplex,Calling $tag,,146.520,,FM,,,,,,,
            simplex,Digital $tag,,441.000,,DMR,1,,,,,,
            """.trimIndent() + "\n",
        )
        val recipe = recipe(alice, """{"name": "Vermont $tag", "targets": ["target-qdmr/qdmr-generic"], "sourceIds": [$sourceId],
            "country": "us", "regions": "VT", "includeSimplex": true}""")
        recipe["spec"]["selection"]["regions"].toList().map { it.asString() }.shouldContain("US-VT")
        // This test checks the expansion itself, so the recipe's default transforms are taken away.
        mockMvc.put("/api/recipes/${recipe["id"].asLong()}/transforms") {
            with(alice)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = "[]"
        }.andExpect { status { isOk() } }

        val preview = json.readTree(mockMvc.get("/api/recipes/${recipe["id"].asLong()}/preview") { with(alice) }.andReturn().response.contentAsString)
        preview["repeaters"].asInt() shouldBe 3
        preview["simplex"].asInt() shouldBe 2

        val runId = start(alice, recipe["id"].asLong())
        val run = awaitFinished(alice, runId)
        run["status"].asString() shouldBe "SUCCEEDED"
        run["counts"]["channels"].asInt() shouldBe 5

        val download = mockMvc.get("/api/generations/$runId/artifact") { with(alice) }
            .andExpect { status { isOk() }; header { string("Content-Type", "application/zip") } }.andReturn().response
        download.getHeader("Content-Disposition")!! shouldContain "vermont-$tag-target-qdmr-"
        val files = unzip(download.contentAsByteArray)
        files.keys shouldContainExactlyInAnyOrder setOf("codeplug.yaml", "README.txt", "report.json", "report.html")

        val yaml = files.getValue("codeplug.yaml")
        yaml shouldContain "name: \"Hill $tag TG 91\""
        yaml shouldContain "name: \"Hill $tag TG 3100\""
        yaml shouldContain "name: \"Valley $tag\""
        yaml shouldContain "rxTone: {ctcss: 100.0 Hz}"
        yaml shouldContain "name: \"Calling $tag\""
        yaml shouldContain "name: \"Digital $tag\""
        yaml shouldContain "name: \"Vermont $tag\""
        yaml shouldContain "introLine1: \"N0CALL\""
        yaml shouldContain "number: 1234567"
        yaml shouldNotContain "Lake $tag"

        val report = json.readTree(files.getValue("report.json"))
        report["entries"].toList().map { it["code"].asString() to it["subject"].asString() }.shouldContain("NO_TALKGROUP_PLAN" to "Bare $tag N3CALL")
        files.getValue("report.html") shouldContain "NO_TALKGROUP_PLAN"

        mockMvc.get("/generations/$runId") { with(alice) }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("Download vermont-$tag")) }
            content { string(org.hamcrest.Matchers.containsString("NO_TALKGROUP_PLAN")) }
        }
    }

    @Test
    fun `a generation is refused without a callsign or DMR ID`() {
        val bob = user()
        val recipe = recipe(bob, """{"name": "No profile", "targets": ["target-qdmr/qdmr-generic"], "includeSimplex": true}""")
        val id = recipe["id"].asLong()

        mockMvc.post("/api/recipes/$id/generations") { with(bob); with(csrf()) }.andExpect {
            status { isConflict() }
            jsonPath("$.needsProfile") { value(true) }
        }
        mockMvc.post("/recipes/$id/generations") { with(bob); with(csrf()); header("HX-Request", "true") }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("Open your profile")) }
        }
        json.readTree(mockMvc.get("/api/generations") { with(bob) }.andReturn().response.contentAsString).size() shouldBe 0
    }

    @Test
    fun `a recipe needs a known target and a name of its own, and stays private`() {
        val carol = user()
        recipe(carol, """{"name": "Odd", "targets": ["target-nothing/none"]}""")["errors"]["targets"].asString() shouldContain "Choose only targets"
        val first = recipe(carol, """{"name": "Twice", "targets": ["target-qdmr/qdmr-generic"]}""")
        recipe(carol, """{"name": "twice", "targets": ["target-qdmr/qdmr-generic"]}""")["errors"]["name"].asString() shouldContain "already"
        recipe(carol, """{"name": "Foreign", "targets": ["target-qdmr/qdmr-generic"], "sourceIds": [999999999]}""")["errors"]["sourceIds"]
            .asString() shouldContain "Choose only"

        val dave = user()
        mockMvc.get("/api/recipes/${first["id"].asLong()}") { with(dave) }.andExpect { status { isNotFound() } }
        mockMvc.post("/api/recipes/${first["id"].asLong()}/generations") { with(dave); with(csrf()) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `the pages render, a finished run's event stream ends at once, and the purge expires old runs`() {
        val erin = user()
        profile(erin)
        val tag = UUID.randomUUID().toString().take(8)
        source(erin, "simplex,Only $tag,,146.550,,FM,,,,,,,\n")
        val recipe = recipe(erin, """{"name": "Pages $tag", "targets": ["target-qdmr/qdmr-generic"], "includeManual": true, "includeSimplex": true}""")
        val recipeId = recipe["id"].asLong()

        mockMvc.get("/recipes") { with(erin) }.andExpect { status { isOk() }; content { string(org.hamcrest.Matchers.containsString("Pages $tag")) } }
        mockMvc.get("/recipes/$recipeId") { with(erin) }.andExpect { status { isOk() }; content { string(org.hamcrest.Matchers.containsString("Generate")) } }
        val started = mockMvc.post("/recipes/$recipeId/generations") { with(erin); with(csrf()); header("HX-Request", "true") }
            .andExpect { status { isOk() } }.andReturn().response.getHeader("HX-Redirect")!!
        val runId = started.substringAfterLast('/').toLong()
        awaitFinished(erin, runId)["status"].asString() shouldBe "SUCCEEDED"

        mockMvc.get("/generations") { with(erin) }.andExpect { status { isOk() }; content { string(org.hamcrest.Matchers.containsString("Pages $tag")) } }
        mockMvc.get("/recipes/$recipeId/generations") { with(erin) }.andExpect { status { isOk() } }
        mockMvc.get("/generations/$runId/panel") { with(erin) }.andExpect { status { isOk() } }
        val events = mockMvc.get("/generations/$runId/events") { with(erin) }.andReturn().response.contentAsString
        events shouldContain "/generations/$runId/panel"
        events shouldContain "event:done"
        mockMvc.get("/generations/$runId") { with(user()) }.andExpect { status { isNotFound() } }

        val artifact = Path.of(json.readTree(mockMvc.get("/api/generations/$runId") { with(erin) }.andReturn().response.contentAsString)["artifactPath"].asString())
        Files.exists(artifact) shouldBe true
        jdbc.sql("UPDATE generation_run SET finished_at = :old WHERE id = :id")
            .param("old", Timestamp.from(Instant.now().minus(8, ChronoUnit.DAYS))).param("id", runId).update()
        generationService.purge()
        json.readTree(mockMvc.get("/api/generations/$runId") { with(erin) }.andReturn().response.contentAsString)["status"].asString() shouldBe "EXPIRED"
        Files.exists(artifact) shouldBe false
        mockMvc.get("/api/generations/$runId/artifact") { with(erin) }.andExpect { status { isNotFound() } }
    }
}
