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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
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
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

/** Deleting a generation on its own (ADR-0028, step 3e). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class GenerationDeleteIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val jdbc: JdbcClient,
) {
    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}").also { login ->
        mockMvc.post("/profile") {
            with(login)
            with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "1234567")
        }
    }

    /** A finished generation of an empty recipe: it succeeds with a ZIP. */
    private fun finishedRun(login: OidcLoginRequestPostProcessor): Long {
        val recipe = mockMvc.post("/api/recipes") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Delete me ${UUID.randomUUID()}", "targets": ["target-qdmr/qdmr-generic"], "includeSimplex": true}"""
        }.andReturn().response.contentAsString
        val started = mockMvc.post("/api/recipes/${json.readTree(recipe)["id"].asLong()}/generations") { with(login); with(csrf()) }
            .andExpect { status { isAccepted() } }.andReturn().response.contentAsString
        val id = json.readTree(started)[0]["id"].asLong()
        repeat(100) {
            val status = json.readTree(mockMvc.get("/api/generations/$id") { with(login) }.andReturn().response.contentAsString)["status"].asString()
            if (status !in setOf("QUEUED", "RUNNING")) return id
            Thread.sleep(100)
        }
        error("generation $id did not finish")
    }

    private fun artifactDir(id: Long): Path = Path.of("build", "test-artifacts", id.toString())

    private fun rows(id: Long): Long =
        jdbc.sql("SELECT count(*) FROM generation_run WHERE id = :id").param("id", id).query(Long::class.java).single()

    @Test
    fun `deleting a generation removes the run and its ZIP`() {
        val alice = user()
        val id = finishedRun(alice)
        Files.isDirectory(artifactDir(id)) shouldBe true

        mockMvc.delete("/api/generations/$id") { with(alice); with(csrf()) }.andExpect { status { isNoContent() } }

        rows(id) shouldBe 0L
        Files.exists(artifactDir(id)) shouldBe false
        mockMvc.get("/api/generations/$id") { with(alice) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `the list's delete button removes the row and says so`() {
        val alice = user()
        val id = finishedRun(alice)
        mockMvc.get("/generations") { with(alice) }.andReturn().response.contentAsString shouldContain "/generations/$id/delete"

        val response = mockMvc.post("/generations/$id/delete") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString

        response shouldContain "Generation deleted"
        rows(id) shouldBe 0L
    }

    @Test
    fun `from its own page, deleting goes back to the list`() {
        val alice = user()
        val id = finishedRun(alice)
        mockMvc.get("/generations/$id") { with(alice) }.andReturn().response.contentAsString shouldContain "Delete this generation"

        mockMvc.post("/generations/$id/delete") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("back", "list")
        }.andExpect { header { string("HX-Redirect", "/generations") } }

        rows(id) shouldBe 0L
    }

    @Test
    fun `another user's generation cannot be deleted`() {
        val id = finishedRun(user())
        val mallory = user()

        mockMvc.delete("/api/generations/$id") { with(mallory); with(csrf()) }.andExpect { status { isNotFound() } }
        mockMvc.post("/generations/$id/delete") { with(mallory); with(csrf()); header("HX-Request", "true") }
            .andExpect { status { isNotFound() } }

        rows(id) shouldBe 1L
    }

    @Test
    fun `a running generation cannot be deleted`() {
        val alice = user()
        val id = finishedRun(alice)
        // Put it back to running, as a generation still at work would be.
        jdbc.sql("UPDATE generation_run SET status = 'RUNNING', finished_at = NULL WHERE id = :id").param("id", id).update()

        mockMvc.delete("/api/generations/$id") { with(alice); with(csrf()) }.andExpect { status { isConflict() } }
        val toast = mockMvc.post("/generations/$id/delete") { with(alice); with(csrf()); header("HX-Request", "true") }
            .andExpect { header { string("HX-Reswap", "none") } }.andReturn().response.contentAsString
        toast shouldContain "still running"
        mockMvc.get("/generations/$id") { with(alice) }.andReturn().response.contentAsString.contains("Delete this generation") shouldBe false

        rows(id) shouldBe 1L
        jdbc.sql("UPDATE generation_run SET status = 'FAILED', finished_at = :now WHERE id = :id")
            .param("id", id).param("now", java.sql.Timestamp.from(Instant.now())).update()
    }
}
