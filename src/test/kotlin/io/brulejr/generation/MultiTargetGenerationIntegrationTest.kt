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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.zip.ZipInputStream

/** Step 3f (ADR-0028): one recipe, several targets, one generation per target. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, TwoContactTargetConfiguration::class, FailingTargetConfiguration::class)
@TestPropertySource(properties = ["dmr.contacts.cache-dir=build/test-contacts-multi-target"])
class MultiTargetGenerationIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val cacheFile = Path.of("build", "test-contacts-multi-target", "radioid-user.csv")
    private val generic = "target-qdmr/qdmr-generic"
    private val twoContacts = "${TwoContactTarget.ID}/two-contacts"
    private val failing = "${FailingTarget.ID}/${FailingTarget.PROFILE}"

    @BeforeEach
    fun seedCache() {
        Files.createDirectories(cacheFile.parent)
        Files.writeString(
            cacheFile,
            """
            RADIO_ID,CALLSIGN,FIRST_NAME,LAST_NAME,CITY,STATE,COUNTRY
            1234501,N0CALL,Alex,Zed,Sampleton,Vermont,United States
            1234502,N1CALL,Bo,Zed,Testville,New Hampshire,United States
            1234503,N2CALL,Cy,Zed,Hilltop,Vermont,United States
            1234505,N4CALL,Eve,Zed,Riverside,Vermont,United States
            """.trimIndent() + "\n",
        )
    }

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}").also { login ->
        mockMvc.post("/profile") {
            with(login)
            with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "1234567")
        }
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

    private fun start(login: OidcLoginRequestPostProcessor, recipeId: Long, target: String? = null): List<Long> {
        val body = mockMvc.post("/api/recipes/$recipeId/generations") {
            with(login)
            with(csrf())
            target?.let { param("target", it) }
        }.andExpect { status { isAccepted() } }.andReturn().response.contentAsString
        return json.readTree(body).toList().map { it["id"].asLong() }
    }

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
    fun `a recipe keeps its targets in order, each once`() {
        val alice = user()
        val recipe = recipe(alice, """{"name": "Order", "targets": ["$twoContacts", "$generic"]}""")
        recipe["targets"].toList().map { it["value"].asString() } shouldContainExactly listOf(twoContacts, generic)

        val id = recipe["id"].asLong()
        val updated = json.readTree(
            mockMvc.put("/api/recipes/$id") {
                with(alice)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Order", "targets": ["$generic", "$twoContacts"]}"""
            }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
        )
        updated["targets"].toList().map { it["value"].asString() } shouldContainExactly listOf(generic, twoContacts)

        recipe(alice, """{"name": "None", "targets": []}""")["errors"]["targets"].asString() shouldContain "at least one"
        recipe(alice, """{"name": "Twice", "targets": ["$generic", "$generic"]}""")["errors"]["targets"].asString() shouldContain "only once"
    }

    @Test
    fun `Generate on a two-target recipe gives two runs, each with its target's file and contact cap`() {
        val bob = user()
        val recipe = recipe(bob, """{"name": "Two radios", "targets": ["$generic", "$twoContacts"], "includeSimplex": true,
            "contactsEnabled": true, "contactRegions": "VT"}""")
        val preview = json.readTree(mockMvc.get("/api/recipes/${recipe["id"].asLong()}/preview") { with(bob) }.andReturn().response.contentAsString)
        preview["targets"].toList().map { it["contactCap"].let { cap -> if (cap.isNull) null else cap.asInt() } } shouldContainExactly listOf(null, 2)

        val runIds = start(bob, recipe["id"].asLong())
        runIds.size shouldBe 2
        val runs = runIds.map { finished(bob, it) }
        runs.map { it["status"].asString() } shouldContainExactly listOf("SUCCEEDED", "SUCCEEDED")
        runs.map { it["target"].asString() } shouldContainExactly listOf(generic, twoContacts)

        val genericFiles = files(bob, runIds[0])
        genericFiles.keys shouldBe setOf("codeplug.yaml", "callsign-db.json", "README.txt", "report.json", "report.html")
        json.readTree(genericFiles.getValue("callsign-db.json"))["users"].size() shouldBe 3
        json.readTree(genericFiles.getValue("report.json"))["deviceProfile"].asString() shouldBe "qdmr-generic"

        val twoFiles = files(bob, runIds[1])
        twoFiles.getValue(TwoContactTarget.FILE).lines().filter { it.isNotBlank() } shouldContainExactly listOf("1234501", "1234503")
        json.readTree(twoFiles.getValue("report.json"))["target"].asString() shouldBe TwoContactTarget.ID
    }

    @Test
    fun `one target failing leaves the other run succeeded`() {
        val carol = user()
        val recipe = recipe(carol, """{"name": "Half broken", "targets": ["$failing", "$generic"], "includeSimplex": true}""")
        val runs = start(carol, recipe["id"].asLong()).map { finished(carol, it) }
        runs.map { it["status"].asString() } shouldContainExactly listOf("FAILED", "SUCCEEDED")
        runs[0]["error"].asString() shouldContain FailingTarget.MESSAGE
        files(carol, runs[1]["id"].asLong()).keys.contains("codeplug.yaml") shouldBe true
    }

    @Test
    fun `one target can be generated alone`() {
        val dave = user()
        val recipe = recipe(dave, """{"name": "Pick one", "targets": ["$generic", "$twoContacts"]}""")
        val id = recipe["id"].asLong()
        val runIds = start(dave, id, twoContacts)
        runIds.size shouldBe 1
        finished(dave, runIds.single())["target"].asString() shouldBe twoContacts

        mockMvc.post("/api/recipes/$id/generations") { with(dave); with(csrf()); param("target", failing) }
            .andExpect { status { isConflict() } }
    }

    @Test
    fun `the pages generate each target or all, and show each run's radio`() {
        val erin = user()
        val id = recipe(erin, """{"name": "Pages", "targets": ["$generic", "$twoContacts"], "includeSimplex": true}""")["id"].asLong()

        val page = mockMvc.get("/recipes/$id") { with(erin) }.andReturn().response.contentAsString
        page shouldContain "Generate all 2"
        page shouldContain "name=\"target\" value=\"$twoContacts\""
        page shouldContain "Two-contact radio"

        // Several runs stay on the recipe page; one opens its own.
        mockMvc.post("/recipes/$id/generations") { with(erin); with(csrf()); header("HX-Request", "true") }
            .andExpect { header { string("HX-Redirect", "/recipes/$id") } }
        val single = mockMvc.post("/recipes/$id/generations") { with(erin); with(csrf()); header("HX-Request", "true"); param("target", generic) }
            .andReturn().response.getHeader("HX-Redirect")!!
        single shouldContain "/generations/"

        val list = mockMvc.get("/generations") { with(erin) }.andReturn().response.contentAsString
        list shouldContain "<th>Radio</th>"
        list shouldContain "title=\"Two contacts: Two-contact radio\">Two-contact radio</td>"
    }

    @Test
    fun `the form adds, moves and removes targets without saving`() {
        val frank = user()
        fun change(op: String, targets: List<String>, index: Int? = null, add: String? = null): String =
            mockMvc.post("/recipes/targets") {
                with(frank)
                with(csrf())
                header("HX-Request", "true")
                param("name", "Draft")
                targets.forEach { param("targets", it) }
                param("op", op)
                index?.let { param("index", it.toString()) }
                add?.let { param("addTarget", it) }
            }.andExpect { status { isOk() } }.andReturn().response.contentAsString

        fun order(html: String) = Regex("name=\"targets\" value=\"([^\"]+)\"").findAll(html).map { it.groupValues[1] }.toList()

        order(change("add", listOf(generic), add = twoContacts)) shouldContainExactly listOf(generic, twoContacts)
        order(change("add", listOf(generic), add = generic)) shouldContainExactly listOf(generic)
        order(change("up", listOf(generic, twoContacts), index = 1)) shouldContainExactly listOf(twoContacts, generic)
        order(change("down", listOf(generic, twoContacts), index = 0)) shouldContainExactly listOf(twoContacts, generic)
        val removed = change("remove", listOf(generic, twoContacts), index = 0)
        order(removed) shouldContainExactly listOf(twoContacts)
        removed shouldContain "value=\"Draft\""
        removed shouldNotContain "Saved."
    }
}
