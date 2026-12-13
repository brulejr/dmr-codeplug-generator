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
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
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
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Step 5e: a recipe for the GD-168 CPS generates its CSV set, and carries an uploaded base export along (ADR-0033). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class AnytoneGenerationIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n"
    private val target = "target-anytone-cps/gd168"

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
                content = """{"name": "GD-168 ${UUID.randomUUID()}", "targets": ["$target"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
    }

    /** A fresh generation's ZIP, by file name. */
    private fun generate(login: OidcLoginRequestPostProcessor, recipeId: Long): Map<String, String> {
        val runId = json.readTree(
            mockMvc.post("/api/recipes/$recipeId/generations") { with(login); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        )[0]["id"].asLong()
        repeat(100) {
            val run = json.readTree(mockMvc.get("/api/generations/$runId") { with(login) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) {
                run["status"].asString() shouldBe "SUCCEEDED"
                val bytes = mockMvc.get("/api/generations/$runId/artifact") { with(login) }.andReturn().response.contentAsByteArray
                return buildMap {
                    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                        generateSequence { zip.nextEntry }.forEach { put(it.name, zip.readAllBytes().toString(Charsets.US_ASCII)) }
                    }
                }
            }
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }

    @Test
    fun `a GD-168 recipe gives the CPS's CSV set, and a base export's settings files join it`() {
        val alice = user()
        val id = recipe(alice)

        val plain = generate(alice, id)
        plain.keys shouldContainAll listOf("Channel.CSV", "RadioIDList.CSV", "Zone.CSV", "TalkGroups.CSV", "codeplug.LST", "README.txt", "report.json")
        plain.getValue("codeplug.LST") shouldStartWith "6\r\n0,\"Channel.CSV\"\r\n"
        plain.getValue("Channel.CSV") shouldContain "\"146.64000\",\"146.04000\",\"A-Analog\""
        plain.getValue("RadioIDList.CSV") shouldContain "\"1\",\"1234567\",\"N0CALL\""
        plain.keys shouldNotContain "OptionalSetting.CSV"

        val base = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                listOf(
                    "export/made-up.LST" to "3\r\n0,\"Channel.CSV\"\r\n4,\"AnalogAddressBook.CSV\"\r\n21,\"OptionalSetting.CSV\"\r\n",
                    "export/AnalogAddressBook.CSV" to "\"made-up book\"\r\n",
                    "export/OptionalSetting.CSV" to "\"made-up settings\"\r\n",
                ).forEach { (name, text) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        mockMvc.multipart(HttpMethod.PUT, "/api/recipes/$id/targets/$target/files/baseExport") {
            file(MockMultipartFile("file", "made-up-export.zip", "application/zip", base))
            with(alice)
            with(csrf())
        }.andExpect { status { isOk() } }

        val withBase = generate(alice, id)
        withBase.getValue("OptionalSetting.CSV") shouldBe "\"made-up settings\"\r\n"
        withBase.getValue("AnalogAddressBook.CSV") shouldBe "\"made-up book\"\r\n"
        withBase.getValue("codeplug.LST") shouldStartWith "8\r\n0,\"Channel.CSV\"\r\n4,\"AnalogAddressBook.CSV\"\r\n21,\"OptionalSetting.CSV\"\r\n"
        withBase.getValue("report.json") shouldContain "BASE_EXPORT_USED"
    }
}
