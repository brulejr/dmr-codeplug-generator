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
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/** Step 4b: a recipe's transform chain is edited, checked when saved, and run in order on every generation. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, SuffixTransformConfiguration::class)
class TransformChainIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n"

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}").also { login ->
        mockMvc.post("/profile") {
            with(login)
            with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "1234567")
        }
    }

    /** A recipe over one made-up DMR repeater with talkgroups 91 and 3100; its default chain is taken away unless kept. */
    private fun recipe(login: OidcLoginRequestPostProcessor, keepDefaults: Boolean = false): Long {
        val source = json.readTree(
            mockMvc.post("/api/sources") {
                with(login)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up ${UUID.randomUUID()}", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.multipart("/api/sources/$source/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", (header + "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:91;TS2:3100\n").toByteArray()))
            with(login)
            with(csrf())
        }.andExpect { status { isCreated() } }
        val id = json.readTree(
            mockMvc.post("/api/recipes") {
                with(login)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Chain ${UUID.randomUUID()}", "targets": ["target-qdmr/qdmr-generic"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        if (!keepDefaults) putTransforms(login, id, "[]").andExpect { status { isOk() } }
        return id
    }

    private fun putTransforms(login: OidcLoginRequestPostProcessor, recipeId: Long, body: String) =
        mockMvc.put("/api/recipes/$recipeId/transforms") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun transforms(login: OidcLoginRequestPostProcessor, recipeId: Long): List<JsonNode> =
        json.readTree(mockMvc.get("/api/recipes/$recipeId") { with(login) }.andReturn().response.contentAsString)["spec"]["transforms"].toList()

    /** The channel names of a fresh generation's codeplug. */
    private fun channelNames(login: OidcLoginRequestPostProcessor, recipeId: Long): List<String> {
        val channels = codeplug(login, recipeId).substringAfter("channels:").substringBefore("\nzones:")
        return Regex("name: \"([^\"]*)\"").findAll(channels).map { it.groupValues[1] }.toList()
    }

    /** A fresh generation's qdmr YAML. */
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

    @Test
    fun `the chain runs in order, each step with its own parameters`() {
        val alice = user()
        val id = recipe(alice)
        channelNames(alice, id) shouldContainExactlyInAnyOrder listOf("Hill TG 91", "Hill TG 3100")

        putTransforms(alice, id, """[{"pluginId": "transform-names", "params": {"template": "{callsign} {tgnum} {ts}"}},
            {"pluginId": "test-suffix", "params": {"suffix": "!"}}]""").andExpect { status { isOk() } }
        channelNames(alice, id) shouldContainExactlyInAnyOrder listOf("N0CALL 91 TS1!", "N0CALL 3100 TS2!")

        // Reversed, the Names step runs last and replaces the suffixed names.
        putTransforms(alice, id, """[{"pluginId": "test-suffix", "params": {"suffix": "!"}},
            {"pluginId": "transform-names", "params": {"template": "{callsign} {tgnum} {ts}"}}]""").andExpect { status { isOk() } }
        channelNames(alice, id) shouldContainExactlyInAnyOrder listOf("N0CALL 91 TS1", "N0CALL 3100 TS2")
    }

    @Test
    fun `a new recipe starts with Zones, Names, Scan lists and Order, giving a zone and a scan list per site`() {
        val alice = user()
        val id = recipe(alice, keepDefaults = true)
        transforms(alice, id).map { it["pluginId"].asString() } shouldContainExactly
            listOf("transform-zones", "transform-names", "transform-scan-lists", "transform-order")
        val yaml = codeplug(alice, id)
        channelNames(alice, id) shouldContainExactlyInAnyOrder listOf("TG 91", "TG 3100")
        yaml shouldContain "name: \"VT Sampleton\""
        yaml.substringAfter("scanLists:") shouldContain "name: \"VT Sampleton\""
    }

    @Test
    fun `bad parameters and unknown transforms are refused when saving, and nothing changes`() {
        val alice = user()
        val id = recipe(alice)
        putTransforms(alice, id, """[{"pluginId": "transform-names", "params": {"template": "{tg}"}}]""").andExpect { status { isOk() } }

        val refused = putTransforms(
            alice, id,
            """[{"pluginId": "transform-names", "params": {"template": "{town}", "abbreviations": "Wide"}},
                {"pluginId": "test-suffix"}, {"pluginId": "transform-nowhere"}]""",
        ).andExpect { status { isBadRequest() } }.andReturn().response.contentAsString
        val errors = json.readTree(refused)["errors"]
        errors.propertyNames().toList().sorted() shouldContainExactly listOf(
            "transforms[0].params.abbreviations", "transforms[0].params.template", "transforms[1].params.suffix", "transforms[2].pluginId",
        )
        transforms(alice, id).map { it["params"]["template"].asString() } shouldContainExactly listOf("{tg}")

        // The page's settings form refuses the same way and keeps what was typed.
        mockMvc.post("/recipes/$id/transforms/0") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("param.template", "{town} {tg}")
        }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("is-invalid")) }
            content { string(org.hamcrest.Matchers.containsString("value=\"{town} {tg}\"")) }
        }
        transforms(alice, id).map { it["params"]["template"].asString() } shouldContainExactly listOf("{tg}")
    }

    @Test
    fun `the Transforms card adds, saves, moves and removes steps`() {
        val alice = user()
        val id = recipe(alice)
        fun change(op: String, index: Int? = null, add: String? = null): String = mockMvc.post("/recipes/$id/transforms") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("op", op)
            index?.let { param("index", it.toString()) }
            add?.let { param("addTransform", it) }
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString

        mockMvc.get("/recipes/$id/transforms") { with(alice) }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("id=\"recipe-transforms\"")) }
            content { string(org.hamcrest.Matchers.containsString("<option value=\"transform-names\">Channels</option>")) }
        }
        change("add", add = "transform-names") shouldContain "aria-label=\"Edit Channels\""
        change("add", add = "test-suffix")
        change("add", add = "transform-nowhere")
        transforms(alice, id).map { it["pluginId"].asString() } shouldContainExactly listOf("transform-names", "test-suffix")

        val saved = mockMvc.post("/recipes/$id/transforms/0") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("param.template", "{city} {tg}")
            param("param.abbreviations", "Wide=Wd")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        saved shouldContain "Transform saved"
        saved shouldNotContain "is-invalid"
        transforms(alice, id)[0]["params"]["template"].asString() shouldBe "{city} {tg}"

        change("up", index = 1)
        transforms(alice, id).map { it["pluginId"].asString() } shouldContainExactly listOf("test-suffix", "transform-names")
        change("remove", index = 0) shouldNotContain "aria-label=\"Remove Suffix (test)\""
        transforms(alice, id).map { it["pluginId"].asString() } shouldContainExactly listOf("transform-names")
        transforms(alice, id)[0]["params"]["abbreviations"].asString() shouldBe "Wide=Wd"

        // Someone else's recipe is not theirs to change.
        mockMvc.post("/recipes/$id/transforms") {
            with(user())
            with(csrf())
            param("op", "remove")
            param("index", "0")
        }.andExpect { status { isNotFound() } }
    }
}
