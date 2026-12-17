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
import io.kotest.matchers.collections.shouldContainExactly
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

/** Step 4d: a recipe's power, bandwidth, network and mode settings reach the generated codeplug. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class RecipeSettingsIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n"
    private val rows = """
        repeater,Bm Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS2:9
        repeater,Tgif Lake,N1CALL,443.450,448.450,DMR,2,,,Sampleton,VT,US,TGIF,TS2:31665
        repeater,Fm Valley,N2CALL,146.940,146.340,FM,,100.0,100.0,Sampleton,VT,US,,
        repeater,Mixed Peak,N3CALL,444.100,449.100,MIXED,3,,,Sampleton,VT,US,BrandMeister,TS1:91
        simplex,Calling,,146.520,,FM,,,,,,,,
        simplex,Digital,,441.000,,DMR,1,,,,,,,
    """.trimIndent() + "\n"

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}").also { login ->
        mockMvc.post("/profile") {
            with(login)
            with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "1234567")
        }
    }

    private fun source(login: OidcLoginRequestPostProcessor): Long {
        val id = json.readTree(
            mockMvc.post("/api/sources") {
                with(login)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up ${UUID.randomUUID()}", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.multipart("/api/sources/$id/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", (header + rows).toByteArray()))
            with(login)
            with(csrf())
        }.andExpect { status { isCreated() } }
        return id
    }

    private fun recipe(login: OidcLoginRequestPostProcessor, body: String): JsonNode = json.readTree(
        mockMvc.post("/api/recipes") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andReturn().response.contentAsString,
    )

    private fun codeplug(login: OidcLoginRequestPostProcessor, recipeId: Long): String {
        val runId = json.readTree(
            mockMvc.post("/api/recipes/$recipeId/generations") { with(login); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        )[0]["id"].asLong()
        repeat(100) {
            val run = json.readTree(mockMvc.get("/api/generations/$runId") { with(login) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) {
                run["status"].asString() shouldBe "SUCCEEDED"
                val bytes = mockMvc.get("/api/generations/$runId/artifact") { with(login) }.andReturn().response.contentAsByteArray
                return ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                    generateSequence { zip.nextEntry }.first { it.name == "codeplug.yaml" }.let { zip.readAllBytes().toString(Charsets.UTF_8) }
                }
            }
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }

    /** Each channel of the YAML as its kind and frequency, such as `dmr 442.1125`. */
    private fun channels(yaml: String): List<String> =
        Regex("  - (dmr|fm):\\n      id: ch\\d+\\n      name: \"[^\"]*\"\\n      rxFrequency: ([0-9.]+) MHz")
            .findAll(yaml.substringAfter("\nchannels:").substringBefore("\nzones:"))
            .map { "${it.groupValues[1]} ${it.groupValues[2]}" }.toList()

    @Test
    fun `DMR on one network at low power leaves out FM, other networks and the FM side of a mixed repeater`() {
        val alice = user()
        val source = source(alice)
        val recipe = recipe(alice, """{"name": "Dmr ${UUID.randomUUID()}", "targets": ["target-qdmr/qdmr-generic"], "sourceIds": [$source],
            "includeSimplex": true, "networks": "bm", "modes": ["DMR"], "power": "LOW"}""")
        recipe["spec"]["selection"]["networks"].toList().map { it.asString() } shouldContainExactly listOf("BrandMeister")
        recipe["spec"]["selection"]["modes"].toList().map { it.asString() } shouldContainExactly listOf("DMR")
        recipe["spec"]["expansion"]["power"].asString() shouldBe "LOW"

        val yaml = codeplug(alice, recipe["id"].asLong())
        channels(yaml) shouldContainExactlyInAnyOrder listOf("dmr 442.1125", "dmr 444.1", "dmr 441.0")
        val channelPart = yaml.substringAfter("\nchannels:").substringBefore("\nzones:")
        channelPart shouldContain "power: Low"
        channelPart shouldNotContain "power: High"
    }

    @Test
    fun `FM only with narrow bandwidth keeps FM repeaters, the FM side of a mixed one and FM simplex`() {
        val alice = user()
        val source = source(alice)
        val recipe = recipe(alice, """{"name": "Fm ${UUID.randomUUID()}", "targets": ["target-qdmr/qdmr-generic"], "sourceIds": [$source],
            "includeSimplex": true, "modes": ["FM"], "bandwidth": "NARROW"}""")
        val yaml = codeplug(alice, recipe["id"].asLong())
        channels(yaml) shouldContainExactlyInAnyOrder listOf("fm 146.94", "fm 444.1", "fm 146.52")
        val channelPart = yaml.substringAfter("\nchannels:").substringBefore("\nzones:")
        channelPart shouldContain "bandwidth: Narrow"
        channelPart shouldNotContain "bandwidth: Wide"
        channelPart shouldContain "power: High"
    }

    @Test
    fun `the form keeps the settings, and both modes ticked means no filter`() {
        val alice = user()
        val source = source(alice)
        val id = recipe(alice, """{"name": "Form ${UUID.randomUUID()}", "targets": ["target-qdmr/qdmr-generic"], "sourceIds": [$source]}""")["id"].asLong()
        // The Sources and Filters tabs each save their own fields (ADR-0048, amendment for 13f).
        mockMvc.post("/recipes/$id") {
            with(alice)
            with(csrf())
            param("name", "Form settings $id")
            param("sourceIds", source.toString())
        }.andExpect { status { is3xxRedirection() } }
        mockMvc.post("/recipes/$id/filters") {
            with(alice)
            with(csrf())
            param("networks", "Brandmeister, TGIF")
            param("modes", "DMR")
            param("modes", "FM")
            param("power", "MID")
            param("bandwidth", "NARROW")
        }.andExpect { status { is3xxRedirection() } }
        val saved = json.readTree(mockMvc.get("/api/recipes/$id") { with(alice) }.andReturn().response.contentAsString)["spec"]
        saved["selection"]["networks"].toList().map { it.asString() } shouldContainExactly listOf("BrandMeister", "TGIF")
        saved["selection"]["modes"].toList() shouldBe emptyList()
        saved["expansion"]["power"].asString() shouldBe "MID"
        saved["expansion"]["bandwidth"].asString() shouldBe "NARROW"
        mockMvc.get("/recipes/$id/filters") { with(alice) }.andExpect {
            content { string(org.hamcrest.Matchers.containsString("value=\"BrandMeister, TGIF\"")) }
            content { string(org.hamcrest.Matchers.containsString("<option value=\"MID\" selected>Medium</option>")) }
            content { string(org.hamcrest.Matchers.containsString("<option value=\"NARROW\" selected>Narrow (12.5 kHz)</option>")) }
        }

        // A bad power is refused.
        mockMvc.post("/api/recipes") {
            with(alice)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Bad ${UUID.randomUUID()}", "targets": ["target-qdmr/qdmr-generic"], "power": "MAX", "modes": ["AM"]}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.errors.power") { exists() }
            jsonPath("$.errors.modes") { exists() }
        }
    }
}
