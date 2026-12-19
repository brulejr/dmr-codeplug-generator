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
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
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
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Step 17b: CPS targets rename no channels; a repeated name is an error in the radio's view, and any error refuses
 * a generation, which writes nothing and keeps its report (ADR-0052, decisions 7 to 9).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class DuplicateNamesIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val jdbc: JdbcClient,
    @Autowired private val generationService: GenerationService,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice: OidcLoginRequestPostProcessor = TestLogins.operator("alice-$tag").also { login ->
        mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
    }
    private val qdmr = "target-qdmr/qdmr-generic"
    private val dm32uv = "target-dm32uv-cps/dm32uv"
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Ridge,N1CALL,443.1125,448.1125,DMR,1,,,Testville,NH,US,BrandMeister,TS1:9990\n"
    private val recipe = recipe()

    private fun recipe(): Long {
        val source = json.readTree(
            mockMvc.post("/api/sources") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up $tag", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.multipart("/api/sources/$source/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", csv.toByteArray()))
            with(alice); with(csrf())
        }.andExpect { status { isCreated() } }
        val id = json.readTree(
            mockMvc.post("/api/recipes") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Duplicates $tag", "targets": ["$qdmr", "$dm32uv"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        chain(id, "off")
        return id
    }

    private fun chain(id: Long, suffix: String) {
        mockMvc.put("/api/recipes/$id/transforms") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(
                listOf(
                    mapOf("pluginId" to "transform-zones"),
                    mapOf("pluginId" to "transform-names", "params" to mapOf("template" to "Parrot", "suffix" to suffix)),
                ),
            )
        }.andExpect { status { isOk() } }
    }

    private fun preview(view: String): JsonNode = json.readTree(
        mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", view) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
    )

    private fun duplicates(node: JsonNode): List<String> =
        node["entries"].toList().filter { it["code"].asString() == "DUPLICATE_CHANNEL_NAME" }.map { it["subject"].asString() }

    /** Generates for every target and waits for the runs, by target. */
    private fun generate(): Map<String, JsonNode> {
        val runs = json.readTree(
            mockMvc.post("/api/recipes/$recipe/generations") { with(alice); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        ).toList().map { it["id"].asLong() }
        return runs.map(::finished).associateBy { "${it["targetPluginId"].asString()}/${it["deviceProfileId"].asString()}" }
    }

    private fun finished(id: Long): JsonNode {
        repeat(150) {
            val run = json.readTree(mockMvc.get("/api/generations/$id") { with(alice) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) return run
            Thread.sleep(100)
        }
        error("generation $id did not finish")
    }

    private fun channelNames(runId: Long): List<String> {
        val bytes = mockMvc.get("/api/generations/$runId/artifact") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray
        val csv = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.first { it.name == "channels.csv" }.let { zip.readAllBytes().toString(Charsets.UTF_8) }
        }
        return csv.lines().drop(1).filter { it.isNotBlank() }.map { it.split(',')[1].trim('"') }
    }

    @Test
    fun `a repeated channel name is an error in the CPS radio's view and nothing in qdmr's`() {
        val radio = preview(dm32uv)
        radio["channels"].toList().map { it["name"].asString() } shouldContainExactly listOf("Parrot", "Parrot")
        duplicates(radio) shouldContainExactly listOf("Parrot")
        duplicates(preview(qdmr)).shouldBeEmpty()
        duplicates(preview("common")).shouldBeEmpty()
    }

    @Test
    fun `a generation with an error is refused, writes nothing and keeps its report, while the other target's run succeeds`() {
        val runs = generate()
        runs.getValue(qdmr)["status"].asString() shouldBe "SUCCEEDED"

        val refused = runs.getValue(dm32uv)
        refused["status"].asString() shouldBe "FAILED"
        refused["error"].asString() shouldBe
            "Refused: 1 error in the report (DUPLICATE_CHANNEL_NAME \"Parrot\"). Nothing was written; fix them and generate again."
        refused["counts"]["errors"].asInt() shouldBe 1
        val id = refused["id"].asLong()
        mockMvc.get("/api/generations/$id/artifact") { with(alice) }.andExpect { status { isNotFound() } }

        val report = json.readTree(mockMvc.get("/api/generations/$id/report") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)
        report["files"].toList().shouldBeEmpty()
        report["entries"].toList().map { it["code"].asString() } shouldContain "DUPLICATE_CHANNEL_NAME"

        val page = mockMvc.get("/generations/$id") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "Refused: 1 error in the report"
        page shouldContain "DUPLICATE_CHANNEL_NAME"
    }

    @Test
    fun `the purge removes an old refused run's report and leaves the run failed`() {
        val id = generate().getValue(dm32uv)["id"].asLong()
        val dir = generationService.datafill().artifactDir.resolve(id.toString())
        Files.exists(dir.resolve("report.json")) shouldBe true

        jdbc.sql("UPDATE generation_run SET finished_at = :old WHERE id = :id")
            .param("old", Timestamp.from(Instant.now().minus(generationService.datafill().retention).minusSeconds(60))).param("id", id).update()
        generationService.purge()

        Files.exists(dir) shouldBe false
        mockMvc.get("/api/generations/$id/report") { with(alice) }.andExpect { status { isNotFound() } }
        finished(id)["status"].asString() shouldBe "FAILED"
    }

    @Test
    fun `with the zone suffix on, the CPS run succeeds and writes the radio view's names`() {
        chain(recipe, "unique")
        val radio = preview(dm32uv)
        duplicates(radio).shouldBeEmpty()
        val names = radio["channels"].toList().map { it["name"].asString() }
        names.toSet().size shouldBe 2

        val run = generate().getValue(dm32uv)
        run["status"].asString() shouldBe "SUCCEEDED"
        run["counts"]["errors"].asInt() shouldBe 0
        channelNames(run["id"].asLong()) shouldContainExactlyInAnyOrder names
    }

    @Test
    fun `a rename on the radio's layer clears the error`() {
        val channel = preview(dm32uv)["channels"].toList().first()["id"].asString()
        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/$channel") {
            with(alice); with(csrf()); param("layer", dm32uv)
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Parrot Hill"}"""
        }.andExpect { status { isOk() } }

        duplicates(preview(dm32uv)).shouldBeEmpty()
        generate().getValue(dm32uv)["status"].asString() shouldBe "SUCCEEDED"
    }
}
