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
import io.kotest.matchers.collections.shouldContainAll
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
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/** Step 5f: a recipe for the DB25-D generates a CPEditor codeplug from the uploaded base, and refuses without one (ADR-0034). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CpeditorGenerationIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n"
    private val target = "target-cpeditor/db25d"

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}").also { login ->
        mockMvc.post("/profile") {
            with(login)
            with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "1234567")
        }
    }

    private fun recipe(login: OidcLoginRequestPostProcessor): Long {
        val source = json.readTree(
            mockMvc.post("/api/sources") {
                with(login)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up ${UUID.randomUUID()}", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        val rows = "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:91;TS2:3100\n" +
            "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n"
        mockMvc.multipart("/api/sources/$source/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", (header + rows).toByteArray()))
            with(login)
            with(csrf())
        }.andExpect { status { isCreated() } }
        return json.readTree(
            mockMvc.post("/api/recipes") {
                with(login)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "DB25-D ${UUID.randomUUID()}", "targets": ["$target"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
    }

    /** A fresh generation's final run, and its ZIP by file name when it succeeded. */
    private fun generate(login: OidcLoginRequestPostProcessor, recipeId: Long): Pair<JsonNode, Map<String, String>> {
        val runId = json.readTree(
            mockMvc.post("/api/recipes/$recipeId/generations") { with(login); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        )[0]["id"].asLong()
        repeat(100) {
            val run = json.readTree(mockMvc.get("/api/generations/$runId") { with(login) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) {
                if (run["status"].asString() != "SUCCEEDED") return run to emptyMap()
                val bytes = mockMvc.get("/api/generations/$runId/artifact") { with(login) }.andReturn().response.contentAsByteArray
                return run to buildMap {
                    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                        generateSequence { zip.nextEntry }.forEach { put(it.name, zip.readAllBytes().toString(Charsets.UTF_8)) }
                    }
                }
            }
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }

    @Test
    fun `a DB25-D recipe needs its base codeplug, and then gives the base with the generated codeplug in it`() {
        val alice = user()
        val id = recipe(alice)

        mockMvc.post("/api/recipes/$id/generations") { with(alice); with(csrf()) }
            .andExpect { status { isConflict() } }.andReturn().response.contentAsString shouldContain "Base codeplug"

        val base = """
            {
              "Device info": {"Model Number": "DB_25D"},
              "Basic parameters": {"Radio name": "OLDNAME", "DMR ID": 7654321, "Language": "English"},
              "Quick messages": ["Made-up message"],
              "Contacts": [], "Scan lists": [], "RX groups": [], "Zones": []
            }
        """.trimIndent()
        mockMvc.multipart(HttpMethod.PUT, "/api/recipes/$id/targets/$target/files/baseCodeplug") {
            file(MockMultipartFile("file", "made-up-base.json", "application/json", base.toByteArray()))
            with(alice)
            with(csrf())
        }.andExpect { status { isOk() } }

        val (run, files) = generate(alice, id)
        run["status"].asString() shouldBe "SUCCEEDED"
        files.keys shouldContainAll listOf("codeplug.json", "README.txt", "report.json")
        val codeplug = json.readTree(files.getValue("codeplug.json"))
        codeplug["Quick messages"][0].asString() shouldBe "Made-up message"
        codeplug["Basic parameters"]["DMR ID"].asInt() shouldBe 1234567
        codeplug["Basic parameters"]["Language"].asString() shouldBe "English"
        val channels = (0 until codeplug["Zones"].size()).flatMap { z ->
            val list = codeplug["Zones"][z]["Channels"]
            (0 until list.size()).map { list[it] }
        }
        channels.map { it["Rx Freq"].asLong() } shouldContainAll listOf(442_112_500L, 146_640_000L)
        (0 until codeplug["Contacts"].size()).map { codeplug["Contacts"][it]["DMR ID"].asInt() } shouldContainAll listOf(91, 3100)
    }
}
