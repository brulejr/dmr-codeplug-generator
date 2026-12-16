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
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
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
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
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

/** Steps 11a and 11b: what a generation wrote, kept beside its report, served by the API and shown on the run's page (ADR-0046). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class RunCodeplugIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val jdbc: JdbcClient,
    @Autowired private val generationService: GenerationService,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice = login("alice-$tag")
    private val bob = login("bob-$tag")
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n" +
        "repeater,Valley,N2CALL,146.7000,146.1000,FM,,100.0,100.0,Testville,NH,US,,\n"
    private val source = source()
    private val recipe = recipe()

    @Test
    fun `a run's codeplug is what it wrote, and stays so as the pool and edits change`() {
        val runId = generate()
        val written = file(runId, "channels.csv").lines().drop(1).filter { it.isNotBlank() }.map { it.split(',')[1].trim('"') }
        val kept = codeplug(runId)
        names(kept) shouldContainExactly written
        kept["zones"].toList().map { it["name"].asString() } shouldContain "NH Testville"
        kept["counts"]["channels"].asInt() shouldBe written.size
        kept["counts"]["repeaters"].asInt() shouldBe 3
        kept["entries"].toList().map { it["stage"].asString() } shouldContain "fit"

        // The recipe changes after the run: its preview follows, the run's codeplug doesn't.
        val ridge = kept["channels"].toList().single { it["name"].asString() == "Ridge" }["id"].asString()
        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/$ridge") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Ridge Top"}"""
        }.andExpect { status { isOk() } }
        names(json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice) }.andReturn().response.contentAsString)) shouldContain "Ridge Top"
        names(codeplug(runId)) shouldContainExactly written
        names(codeplug(runId)) shouldNotContain "Ridge Top"
    }

    @Test
    fun `another user's run, a run that kept none and a deleted or expired run are 404`() {
        val runId = generate()
        mockMvc.get("/api/generations/$runId/codeplug") { with(bob) }.andExpect { status { isNotFound() } }

        val kept = dir(runId).resolve("codeplug.json")
        Files.exists(kept) shouldBe true
        ZipInputStream(ByteArrayInputStream(artifact(runId))).use { zip -> generateSequence { zip.nextEntry }.map { it.name }.toList() } shouldNotContain "codeplug.json"
        Files.delete(kept)
        mockMvc.get("/api/generations/$runId/codeplug") { with(alice) }.andExpect { status { isNotFound() } }

        val deleted = generate()
        val deletedFile = dir(deleted).resolve("codeplug.json")
        mockMvc.delete("/api/generations/$deleted") { with(alice); with(csrf()) }.andExpect { status { is2xxSuccessful() } }
        Files.exists(deletedFile) shouldBe false
        mockMvc.get("/api/generations/$deleted/codeplug") { with(alice) }.andExpect { status { isNotFound() } }

        val expired = generate()
        val expiredFile = dir(expired).resolve("codeplug.json")
        jdbc.sql("UPDATE generation_run SET finished_at = :old WHERE id = :id")
            .param("old", Timestamp.from(Instant.now().minus(400, ChronoUnit.DAYS))).param("id", expired).update()
        generationService.purge()
        Files.exists(expiredFile) shouldBe false
        mockMvc.get("/api/generations/$expired/codeplug") { with(alice) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `the run's page has a Codeplug card with the run's zones and channels, or a note when it kept none`() {
        val runId = generate()
        val page = mockMvc.get("/generations/$runId") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "data-section=\"run-codeplug\""
        page shouldContain "hx-get=\"/generations/$runId/codeplug\""
        // The report folds, shut at first, below the Codeplug card.
        page shouldContain "data-section=\"run-report\""
        (page.indexOf("data-section=\"run-codeplug\"") < page.indexOf("data-section=\"run-report\"")) shouldBe true
        Regex("<details[^>]*data-section=\"run-report\"[^>]*>").find(page)!!.value.contains(" open") shouldBe false

        val card = fragment(runId)
        card shouldContain "What this run wrote"
        card shouldContain "NH Testville"
        card shouldContain "Ridge"
        // The counts are the Run card's, not repeated in this one.
        card shouldNotContain "badge bg-body-tertiary"
        // The run's page shows its report already; the card leaves it out.
        card shouldNotContain ">Report <"
        mockMvc.get("/generations/$runId/codeplug") { with(bob) }.andExpect { status { isNotFound() } }

        Files.delete(dir(runId).resolve("codeplug.json"))
        fragment(runId) shouldContain "This run kept no codeplug"
    }

    private fun fragment(runId: Long): String =
        mockMvc.get("/generations/$runId/codeplug") { with(alice); header("HX-Request", "true") }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    private fun codeplug(runId: Long): JsonNode =
        json.readTree(mockMvc.get("/api/generations/$runId/codeplug") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    private fun names(codeplug: JsonNode): List<String> = codeplug["channels"].toList().map { it["name"].asString() }

    private fun dir(runId: Long): Path =
        Path.of(json.readTree(mockMvc.get("/api/generations/$runId") { with(alice) }.andReturn().response.contentAsString)["artifactPath"].asString()).parent

    private fun artifact(runId: Long): ByteArray = mockMvc.get("/api/generations/$runId/artifact") { with(alice) }.andReturn().response.contentAsByteArray

    private fun file(runId: Long, name: String): String =
        ZipInputStream(ByteArrayInputStream(artifact(runId))).use { zip ->
            generateSequence { zip.nextEntry }.first { it.name == name }.let { zip.readAllBytes().toString(Charsets.UTF_8) }
        }

    /** A finished, successful run of the recipe's one target. */
    private fun generate(): Long {
        val runId = json.readTree(
            mockMvc.post("/api/recipes/$recipe/generations") { with(alice); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        )[0]["id"].asLong()
        repeat(200) {
            val run = json.readTree(mockMvc.get("/api/generations/$runId") { with(alice) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) {
                run["status"].asString() shouldBe "SUCCEEDED"
                return runId
            }
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }

    private fun login(name: String): OidcLoginRequestPostProcessor =
        TestLogins.operator(name).also { login ->
            mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
        }

    private fun source(): Long {
        val id = json.readTree(
            mockMvc.post("/api/sources") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up $tag", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.multipart("/api/sources/$id/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", csv.toByteArray()))
            with(alice); with(csrf())
        }.andExpect { status { isCreated() } }
        return id
    }

    private fun recipe(): Long = json.readTree(
        mockMvc.post("/api/recipes") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Run codeplug $tag", "targets": ["target-dm32uv-cps/dm32uv"], "sourceIds": [$source]}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
    )["id"].asLong()
}
