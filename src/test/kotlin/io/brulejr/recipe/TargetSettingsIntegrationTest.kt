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

package io.brulejr.recipe

import io.brulejr.TestcontainersConfiguration
import io.brulejr.security.TestLogins
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.zip.ZipInputStream

/** Step 5b: a recipe target's own settings and base file (ADR-0030). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, BaseFileTargetConfiguration::class)
class TargetSettingsIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val target = "${BaseFileTarget.ID}/${BaseFileTarget.PROFILE}"
    private val generic = "target-qdmr/qdmr-generic"
    private val fileDir = Path.of("build", "test-recipe-files")

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}").also { login ->
        mockMvc.post("/profile") {
            with(login)
            with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "1234567")
        }
    }

    private fun recipe(login: OidcLoginRequestPostProcessor, targets: String): Long = json.readTree(
        mockMvc.post("/api/recipes") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Base ${UUID.randomUUID()}", "targets": [$targets], "includeSimplex": true}"""
        }.andReturn().response.contentAsString,
    )["id"].asLong()

    private fun settings(login: OidcLoginRequestPostProcessor, id: Long, body: String): ResultActionsDsl =
        mockMvc.put("/api/recipes/$id/targets/$target/settings") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun upload(login: OidcLoginRequestPostProcessor, id: Long, name: String, text: String): ResultActionsDsl =
        mockMvc.multipart(HttpMethod.PUT, "/api/recipes/$id/targets/$target/files/base") {
            file(MockMultipartFile("file", name, "text/plain", text.toByteArray()))
            with(login)
            with(csrf())
        }

    private fun tree(actions: ResultActionsDsl): JsonNode = json.readTree(actions.andReturn().response.contentAsString)

    private fun finished(login: OidcLoginRequestPostProcessor, runId: Long): JsonNode {
        repeat(100) {
            val run = json.readTree(mockMvc.get("/api/generations/$runId") { with(login) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) return run
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }

    private fun files(login: OidcLoginRequestPostProcessor, runId: Long): Map<String, String> = buildMap {
        val bytes = mockMvc.get("/api/generations/$runId/artifact") { with(login) }.andReturn().response.contentAsByteArray
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.forEach { put(it.name, zip.readAllBytes().toString(Charsets.UTF_8)) }
        }
    }

    @Test
    fun `settings are checked when saved and reach the plugin with its base file`() {
        val alice = user()
        val id = recipe(alice, "\"$target\", \"$generic\"")

        tree(settings(alice, id, """{"label": "lower"}""").andExpect { status { isBadRequest() } })["errors"]["params.label"].asString() shouldContain "expected format"
        tree(settings(alice, id, """{"colour": "RED"}""").andExpect { status { isBadRequest() } })["errors"]["params.colour"].asString() shouldContain "not a parameter"
        tree(settings(alice, id, """{"base": "x.txt"}""").andExpect { status { isBadRequest() } })["errors"]["params.base"].asString() shouldContain "file upload"

        // The base file is required: generating is refused until it is uploaded.
        val refused = mockMvc.post("/api/recipes/$id/generations") { with(alice); with(csrf()) }
            .andExpect { status { isConflict() } }.andReturn().response.contentAsString
        json.readTree(refused)["error"].asString() shouldContain "Base file uploaded"

        tree(upload(alice, id, "base.csv", "made up").andExpect { status { isBadRequest() } })["error"].asString() shouldContain ".txt"
        upload(alice, id, "empty.txt", "").andExpect { status { isBadRequest() } }
        tree(upload(alice, id, "../made-up base.txt", "MADE UP BASE\n").andExpect { status { isOk() } })["filename"].asString() shouldBe "made-up_base.txt"

        val saved = tree(settings(alice, id, """{"label": " VT "}""").andExpect { status { isOk() } })
        saved["spec"]["targetSettings"][target]["label"].asString() shouldBe "VT"

        val runIds = json.readTree(
            mockMvc.post("/api/recipes/$id/generations") { with(alice); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        ).toList().map { it["id"].asLong() }
        val runs = runIds.map { finished(alice, it) }
        runs.map { it["status"].asString() } shouldBe listOf("SUCCEEDED", "SUCCEEDED")
        files(alice, runIds[0]).getValue(BaseFileTarget.FILE) shouldBe "VT\nMADE UP BASE\n"
    }

    @Test
    fun `a base file is private and goes with its target and its recipe`() {
        val bob = user()
        val carol = user()
        val id = recipe(bob, "\"$target\"")
        upload(bob, id, "base.txt", "BOB'S BASE").andExpect { status { isOk() } }
        settings(bob, id, """{"label": "BOB"}""").andExpect { status { isOk() } }
        Files.exists(fileDir.resolve(id.toString())) shouldBe true

        upload(carol, id, "base.txt", "CAROL").andExpect { status { isNotFound() } }
        mockMvc.get("/api/recipes/$id/files") { with(carol) }.andExpect { status { isNotFound() } }
        mockMvc.delete("/api/recipes/$id/targets/$target/files/base") { with(carol); with(csrf()) }.andExpect { status { isNotFound() } }
        tree(mockMvc.get("/api/recipes/$id/files") { with(bob) })[0]["filename"].asString() shouldBe "base.txt"

        // Taking the target off the recipe takes its settings and file with it.
        val updated = tree(
            mockMvc.put("/api/recipes/$id") {
                with(bob)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Bob's", "targets": ["$generic"]}"""
            }.andExpect { status { isOk() } },
        )
        updated["spec"]["targetSettings"].size() shouldBe 0
        tree(mockMvc.get("/api/recipes/$id/files") { with(bob) }).size() shouldBe 0
        Files.list(fileDir.resolve(id.toString())).use { it.count() } shouldBe 0L

        // Deleting the recipe removes its files.
        mockMvc.put("/api/recipes/$id") {
            with(bob)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Bob's", "targets": ["$target"]}"""
        }.andExpect { status { isOk() } }
        upload(bob, id, "base.txt", "BOB'S BASE AGAIN").andExpect { status { isOk() } }
        mockMvc.delete("/api/recipes/$id") { with(bob); with(csrf()) }.andExpect { status { isNoContent() } }
        Files.exists(fileDir.resolve(id.toString())) shouldBe false
    }

    @Test
    fun `the recipe page edits a target's settings and file`() {
        val dave = user()
        val id = recipe(dave, "\"$target\", \"$generic\"")

        val page = mockMvc.get("/recipes/$id/targets") { with(dave) }.andReturn().response.contentAsString
        page shouldContain "Target settings"
        page shouldContain "Not uploaded yet"

        val refused = mockMvc.post("/recipes/$id/target-settings") {
            with(dave)
            with(csrf())
            header("HX-Request", "true")
            param("target", target)
            param("param.label", "lower")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        refused shouldContain "is not in the expected format"

        val uploaded = mockMvc.multipart("/recipes/$id/target-files") {
            file(MockMultipartFile("file", "base.txt", "text/plain", "MADE UP".toByteArray()))
            param("target", target)
            param("key", "base")
            header("HX-Request", "true")
            with(dave)
            with(csrf())
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        uploaded shouldContain "base.txt"
        uploaded shouldContain "File uploaded"

        val removed = mockMvc.post("/recipes/$id/target-files/delete") {
            with(dave)
            with(csrf())
            header("HX-Request", "true")
            param("target", target)
            param("key", "base")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        removed shouldContain "Not uploaded yet"
    }
}
