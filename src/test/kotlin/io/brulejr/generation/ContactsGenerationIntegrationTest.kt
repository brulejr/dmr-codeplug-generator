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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Step 2b: a recipe's contacts streamed from the contact cache into the ZIP, capped by the
 * radio and the recipe, and never stored (ADR-0025). The cache holds a made-up RadioID file;
 * the download URL points nowhere, so nothing is fetched.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, TwoContactTargetConfiguration::class)
@TestPropertySource(properties = ["dmr.contacts.cache-dir=build/test-contacts-generation"])
class ContactsGenerationIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val jdbc: JdbcClient,
) {
    private val cacheFile = Path.of("build", "test-contacts-generation", "radioid-user.csv")
    private val tag = UUID.randomUUID().toString().take(8)

    @BeforeEach
    fun seedCache() {
        Files.createDirectories(cacheFile.parent)
        Files.writeString(
            cacheFile,
            """
            RADIO_ID,CALLSIGN,FIRST_NAME,LAST_NAME,CITY,STATE,COUNTRY
            1234501,N0CALL,Alex,Zed$tag,Sampleton,Vermont,United States
            1234502,N1CALL,Bo,Zed$tag,Testville,New Hampshire,United States
            1234503,N2CALL,Cy,Zed$tag,Hilltop,Vermont,United States
            1234504,N3CALL,Di,Zed$tag,Lakeside,Ontario,Canada
            1234505,N4CALL,Eve,Zed$tag,Riverside,Vermont,United States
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

    /** Generates [recipeId] and returns the finished run. */
    private fun generate(login: OidcLoginRequestPostProcessor, recipeId: Long): JsonNode {
        val started = mockMvc.post("/api/recipes/$recipeId/generations") { with(login); with(csrf()) }
            .andExpect { status { isAccepted() } }.andReturn().response.contentAsString
        val runId = json.readTree(started)[0]["id"].asLong()
        repeat(100) {
            val run = json.readTree(mockMvc.get("/api/generations/$runId") { with(login) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) return run
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }

    private fun files(login: OidcLoginRequestPostProcessor, run: JsonNode): Map<String, String> = buildMap {
        val bytes = mockMvc.get("/api/generations/${run["id"].asLong()}/artifact") { with(login) }.andReturn().response.contentAsByteArray
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.forEach { put(it.name, zip.readAllBytes().toString(Charsets.UTF_8)) }
        }
    }

    private fun codes(files: Map<String, String>): List<String> =
        json.readTree(files.getValue("report.json"))["entries"].toList().map { it["code"].asString() }

    /** How many rows of the whole database mention [text]. */
    private fun rowsMentioning(text: String): Int {
        val tables = jdbc.sql("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE'")
            .query(String::class.java).list()
        return tables.sumOf { table ->
            jdbc.sql("SELECT count(*) FROM \"$table\" AS r WHERE r::text LIKE :text").param("text", "%$text%").query(Int::class.java).single()
        }
    }

    @Test
    fun `contacts are in the ZIP and nowhere in the database`() {
        val alice = user()
        val recipe = recipe(alice, """{"name": "Contacts $tag", "targets": ["target-qdmr/dm32uv"], "includeSimplex": true,
            "contactsEnabled": true, "contactCountries": "united states", "contactRegions": "Vermont"}""")
        recipe["spec"]["contacts"]["enabled"].asBoolean() shouldBe true
        recipe["spec"]["contacts"]["pluginId"].asString() shouldBe "source-radioid-contacts"

        val preview = json.readTree(mockMvc.get("/api/recipes/${recipe["id"].asLong()}/preview") { with(alice) }.andReturn().response.contentAsString)
        preview["targets"][0]["contactCap"].asInt() shouldBe 50_000
        preview["targets"][0]["contactsCappedByDevice"].asBoolean() shouldBe true
        preview["contacts"]["cache"]["present"].asBoolean() shouldBe true

        val run = generate(alice, recipe["id"].asLong())
        run["status"].asString() shouldBe "SUCCEEDED"
        run["counts"]["contacts"].asInt() shouldBe 3

        val files = files(alice, run)
        files.keys shouldContain "callsign-db.json"
        val users = json.readTree(files.getValue("callsign-db.json"))["users"].toList()
        users.map { it["id"].asInt() } shouldContainExactly listOf(1234501, 1234503, 1234505)
        users.first()["fname"].asString() shouldBe "Alex Zed$tag"
        files.getValue("README.txt") shouldContain "dmrconf write-db --radio=dm32uv --id=1234567 --database=callsign-db.json"
        codes(files) shouldNotContain "CONTACTS_CAPPED"
        rowsMentioning("Zed$tag") shouldBe 0
    }

    @Test
    fun `the radio's maximum cuts the list with a warning, the recipe's own limit without one`() {
        val bob = user()
        val byRadio = recipe(bob, """{"name": "Radio cap $tag", "targets": ["target-two-contacts/two-contacts"], "contactsEnabled": true}""")
        val byRecipe = recipe(bob, """{"name": "Recipe cap $tag", "targets": ["target-two-contacts/two-contacts"], "contactsEnabled": true,
            "contactLimit": "1"}""")

        val radioFiles = files(bob, generate(bob, byRadio["id"].asLong()))
        radioFiles.getValue(TwoContactTarget.FILE).lines().filter { it.isNotEmpty() } shouldContainExactly listOf("1234501", "1234502")
        codes(radioFiles) shouldContain "CONTACTS_CAPPED"

        val recipeFiles = files(bob, generate(bob, byRecipe["id"].asLong()))
        recipeFiles.getValue(TwoContactTarget.FILE).lines().filter { it.isNotEmpty() } shouldContainExactly listOf("1234501")
        codes(recipeFiles) shouldNotContain "CONTACTS_CAPPED"
    }

    @Test
    fun `no matching contact is a warning, and contacts off writes no call-sign database`() {
        val carol = user()
        val none = recipe(carol, """{"name": "Nobody $tag", "targets": ["target-qdmr/qdmr-generic"], "includeSimplex": true,
            "contactsEnabled": true, "contactCountries": "Germany"}""")
        val off = recipe(carol, """{"name": "Off $tag", "targets": ["target-qdmr/qdmr-generic"], "includeSimplex": true}""")

        val noneFiles = files(carol, generate(carol, none["id"].asLong()))
        noneFiles.keys shouldNotContain "callsign-db.json"
        codes(noneFiles) shouldContain "CONTACTS_NONE"

        val offFiles = files(carol, generate(carol, off["id"].asLong()))
        offFiles.keys shouldNotContain "callsign-db.json"
        codes(offFiles) shouldNotContain "CONTACTS_NONE"
    }

    @Test
    fun `without a cached list or a working download the generation fails`() {
        Files.delete(cacheFile)
        val dave = user()
        val recipe = recipe(dave, """{"name": "Unavailable $tag", "targets": ["target-qdmr/qdmr-generic"], "contactsEnabled": true}""")

        val run = generate(dave, recipe["id"].asLong())

        run["status"].asString() shouldBe "FAILED"
        run["error"].asString() shouldContain "unavailable"
    }

    @Test
    fun `a contact limit must be a whole number in range`() {
        val erin = user()
        recipe(erin, """{"name": "Bad $tag", "targets": ["target-qdmr/qdmr-generic"], "contactsEnabled": true, "contactLimit": "lots"}""")["errors"]["contactLimit"].asString() shouldContain "whole number"
        recipe(erin, """{"name": "Big $tag", "targets": ["target-qdmr/qdmr-generic"], "contactsEnabled": true, "contactLimit": "2,000,000"}""")["errors"]["contactLimit"].asString() shouldContain "whole number"
        recipe(erin, """{"name": "Fine $tag", "targets": ["target-qdmr/qdmr-generic"], "contactsEnabled": true, "contactLimit": "10,000"}""")["spec"]["contacts"]["limit"].asInt() shouldBe 10_000
    }

    @Test
    fun `the Codeplug card counts the matching contacts and what each radio gets, from the cached list`() {
        val dana = user()
        val both = recipe(dana, """{"name": "Count $tag", "targets": ["target-qdmr/qdmr-generic", "target-two-contacts/two-contacts"],
            "contactsEnabled": true, "contactCountries": "united states", "contactRegions": "Vermont"}""")["id"].asLong()

        val contacts = json.readTree(mockMvc.get("/api/recipes/$both/codeplug") { with(dana) }.andExpect { status { isOk() } }
            .andReturn().response.contentAsString)["contacts"]
        contacts["matching"].asInt() shouldBe 3
        contacts["targets"].toList().map { it["contacts"].asInt() } shouldContainExactly listOf(3, 2)
        contacts["targets"][1]["cappedByDevice"].asBoolean() shouldBe true

        val card = mockMvc.get("/recipes/$both/codeplug") { with(dana) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        card shouldContain "<strong>3</strong> match"
        card shouldContain "the radio's limit"

        // The recipe's own limit cuts every radio.
        val limited = recipe(dana, """{"name": "Limited $tag", "targets": ["target-qdmr/qdmr-generic", "target-two-contacts/two-contacts"],
            "contactsEnabled": true, "contactCountries": "united states", "contactRegions": "Vermont", "contactLimit": "1"}""")["id"].asLong()
        json.readTree(mockMvc.get("/api/recipes/$limited/codeplug") { with(dana) }.andReturn().response.contentAsString)["contacts"]["targets"]
            .toList().map { it["contacts"].asInt() } shouldContainExactly listOf(1, 1)

        // With contacts off, there is no count.
        val off = recipe(dana, """{"name": "Off $tag", "targets": ["target-qdmr/qdmr-generic"]}""")["id"].asLong()
        json.readTree(mockMvc.get("/api/recipes/$off/codeplug") { with(dana) }.andReturn().response.contentAsString)["contacts"].isNull shouldBe true
    }
}
