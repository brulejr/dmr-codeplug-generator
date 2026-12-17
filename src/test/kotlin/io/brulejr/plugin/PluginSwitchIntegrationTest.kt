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

package io.brulejr.plugin

import io.brulejr.TestcontainersConfiguration
import io.brulejr.generation.SuffixTransform
import io.brulejr.generation.SuffixTransformConfiguration
import io.brulejr.generation.TwoContactTarget
import io.brulejr.generation.TwoContactTargetConfiguration
import io.brulejr.ingest.TestFeedConfiguration
import io.brulejr.ingest.TestFeedPlugin
import io.brulejr.security.TestLogins
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.AfterEach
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
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 6b: plugins switched on and off at runtime by an admin (ADR-0035, ADR-0037). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(
    TestcontainersConfiguration::class,
    TestFeedConfiguration::class,
    SuffixTransformConfiguration::class,
    TwoContactTargetConfiguration::class,
)
class PluginSwitchIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val admin = TestLogins.admin("admin-$tag")
    private val sources = mutableListOf<Long>()
    private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n"

    @AfterEach
    fun cleanUp() {
        listOf(TestFeedPlugin.ID, SuffixTransform.ID, TwoContactTarget.ID, "source-csv-import").forEach { switch(it, true) }
        sources.forEach { id ->
            repeat(100) { if (runs(id).none { it["status"].asString() == "RUNNING" }) return@repeat else Thread.sleep(100) }
            mockMvc.delete("/api/sources/$id") { with(admin); with(csrf()) }
        }
    }

    @Test
    fun `operators cannot see or switch plugins`() {
        val operator = TestLogins.operator("operator-$tag")
        mockMvc.get("/admin/plugins") { with(operator) }.andExpect { status { isForbidden() } }
        mockMvc.get("/api/admin/plugins") { with(operator) }.andExpect { status { isForbidden() } }
        mockMvc.put("/api/admin/plugins/${TestFeedPlugin.ID}") {
            with(operator)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"enabled": false}"""
        }.andExpect { status { isForbidden() } }
        mockMvc.post("/admin/plugins/${TestFeedPlugin.ID}") { with(operator); with(csrf()); param("enabled", "false") }
            .andExpect { status { isForbidden() } }
    }

    @Test
    fun `the Plugins page lists every plugin and records who switched it`() {
        mockMvc.post("/admin/plugins/${SuffixTransform.ID}") { with(admin); with(csrf()); param("enabled", "false") }
            .andExpect { status { is3xxRedirection() } }

        val plugins = list("/api/admin/plugins")
        val suffix = plugins.single { it["descriptor"]["id"].asString() == SuffixTransform.ID }
        suffix["enabled"].asBoolean() shouldBe false
        suffix["setting"]["changedBy"].asString() shouldBe "user-admin-$tag"
        plugins.single { it["descriptor"]["id"].asString() == "target-qdmr" }["enabled"].asBoolean() shouldBe true

        val page = mockMvc.get("/admin/plugins") { with(admin) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "Switch on"
        page shouldContain """<input type="hidden" name="enabled" value="true">"""
        page shouldContain """<input type="hidden" name="enabled" value="false">"""
        page shouldContain "by user-admin-$tag"
        mockMvc.put("/api/admin/plugins/no-such-plugin") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"enabled": false}"""
        }.andExpect { status { isNotFound() } }

        val health = json.readTree(mockMvc.get("/actuator/health") { with(admin) }.andReturn().response.contentAsString)
        health["components"]["plugin"]["details"]["off"].toList().map { it.asString() } shouldBe listOf(SuffixTransform.ID)
    }

    @Test
    fun `an off source plugin is not offered, does not run, and its scheduled runs are recorded as skipped`() {
        val feed = createFeed("Feed $tag", "0 0 6 * * *")
        switch(TestFeedPlugin.ID, false)

        mockMvc.post("/api/sources") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Another $tag", "pluginId": "${TestFeedPlugin.ID}", "params": {"url": "http://127.0.0.1:9/feed.csv"}}"""
        }.andExpect { status { isBadRequest() } }.andReturn().response.contentAsString shouldContain "switched off"
        mockMvc.get("/sources/new") { with(admin) }.andReturn().response.contentAsString shouldNotContain TestFeedPlugin.ID
        mockMvc.post("/api/sources/$feed/runs") { with(admin); with(csrf()) }.andExpect { status { isConflict() } }
        mockMvc.get("/sources/$feed") { with(admin) }.andReturn().response.contentAsString shouldContain "plugin off"

        // A schedule that fires every second records skipped runs while the plugin is off.
        mockMvc.put("/api/sources/$feed/schedule") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"schedule": "* * * * * *", "enabled": true}"""
        }.andExpect { status { isOk() } }
        val skipped = awaitRun(feed)
        skipped["status"].asString() shouldBe "SKIPPED"
        skipped["trigger"].asString() shouldBe "SCHEDULE"
        skipped["error"].asString() shouldContain "switched off"
        mockMvc.put("/api/sources/$feed/schedule") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"schedule": "0 0 6 * * *", "enabled": true}"""
        }.andExpect { status { isOk() } }

        switch(TestFeedPlugin.ID, true)
        mockMvc.post("/api/sources/$feed/runs") { with(admin); with(csrf()) }.andExpect { status { isAccepted() } }
    }

    @Test
    fun `an off upload plugin refuses uploads, and takes them again when switched on`() {
        val operator = user()
        val source = importSource(operator)
        switch("source-csv-import", false)

        upload(operator, source).andExpect { status { isConflict() } }

        switch("source-csv-import", true)
        upload(operator, source).andExpect { status { isCreated() } }
    }

    @Test
    fun `an off transform or target refuses generation up front, and switching on restores the recipe unchanged`() {
        val operator = user()
        val source = importSource(operator)
        upload(operator, source).andExpect { status { isCreated() } }
        val recipe = recipe(operator, source, listOf("target-qdmr/qdmr-generic", "${TwoContactTarget.ID}/two-contacts"))
        mockMvc.put("/api/recipes/$recipe/transforms") {
            with(operator)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """[{"pluginId": "${SuffixTransform.ID}", "params": {"suffix": "-x"}}]"""
        }.andExpect { status { isOk() } }
        val before = spec(operator, recipe)

        switch(SuffixTransform.ID, false)
        generate(operator, recipe).andExpect { status { isConflict() } }.andReturn().response.contentAsString shouldContain "switched off"
        val page = mockMvc.get("/recipes/$recipe/transforms") { with(operator) }.andReturn().response.contentAsString
        page shouldContain "Switched off by an admin"
        page shouldNotContain "<option value=\"${SuffixTransform.ID}\">"
        // The Recipes list says so too.
        mockMvc.get("/recipes") { with(operator) }.andReturn().response.contentAsString shouldContain "Suffix (test) off</span>"
        mockMvc.put("/api/recipes/$recipe/transforms") {
            with(operator)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """[{"pluginId": "${SuffixTransform.ID}", "params": {"suffix": "-x"}}, {"pluginId": "${SuffixTransform.ID}", "params": {"suffix": "-x"}}]"""
        }.andExpect { status { isOk() } }
        mockMvc.put("/api/recipes/$recipe/transforms") {
            with(operator)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """[{"pluginId": "${SuffixTransform.ID}", "params": {"suffix": "-x"}}]"""
        }.andExpect { status { isOk() } }
        switch(SuffixTransform.ID, true)

        switch(TwoContactTarget.ID, false)
        generate(operator, recipe, "${TwoContactTarget.ID}/two-contacts").andExpect { status { isConflict() } }
        generate(operator, recipe, "target-qdmr/qdmr-generic").andExpect { status { isAccepted() } }
        mockMvc.post("/api/recipes") {
            with(operator)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "New $tag", "targets": ["${TwoContactTarget.ID}/two-contacts"], "sourceIds": [$source]}"""
        }.andExpect { status { isBadRequest() } }.andReturn().response.contentAsString shouldContain "switched off"
        mockMvc.get("/recipes/new") { with(operator) }.andReturn().response.contentAsString shouldNotContain "<option value=\"${TwoContactTarget.ID}/two-contacts\">"

        switch(TwoContactTarget.ID, true)
        spec(operator, recipe) shouldBe before
        generate(operator, recipe).andExpect { status { isAccepted() } }
    }

    private fun switch(id: String, enabled: Boolean) {
        mockMvc.put("/api/admin/plugins/$id") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"enabled": $enabled}"""
        }.andExpect { status { isOk() } }
    }

    private fun list(path: String): List<JsonNode> =
        json.readTree(mockMvc.get(path) { with(admin) }.andExpect { status { isOk() } }.andReturn().response.contentAsString).toList()

    private fun runs(id: Long): List<JsonNode> =
        json.readTree(mockMvc.get("/api/sources/$id/runs") { with(admin) }.andReturn().response.contentAsString).toList()

    private fun awaitRun(id: Long): JsonNode {
        repeat(150) {
            runs(id).firstOrNull { it["status"].asString() != "RUNNING" }?.let { return it }
            Thread.sleep(100)
        }
        error("no run of source $id")
    }

    private fun createFeed(name: String, schedule: String): Long {
        val body = mockMvc.post("/api/sources") {
            with(admin)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "$name", "pluginId": "${TestFeedPlugin.ID}", "params": {"url": "http://127.0.0.1:9/feed.csv"}, "schedule": "$schedule"}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        return json.readTree(body)["id"].asLong().also { sources += it }
    }

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}").also { login ->
        mockMvc.post("/profile") {
            with(login)
            with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "1234567")
        }
    }

    private fun importSource(login: OidcLoginRequestPostProcessor): Long {
        val body = mockMvc.post("/api/sources") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Made up ${UUID.randomUUID()}", "pluginId": "source-csv-import"}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        return json.readTree(body)["id"].asLong()
    }

    private fun upload(login: OidcLoginRequestPostProcessor, source: Long): ResultActionsDsl =
        mockMvc.multipart("/api/sources/$source/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", (header + "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:91;TS2:3100\n").toByteArray()))
            with(login)
            with(csrf())
        }

    private fun recipe(login: OidcLoginRequestPostProcessor, source: Long, targets: List<String>): Long {
        val body = mockMvc.post("/api/recipes") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Switch $tag ${UUID.randomUUID()}", "targets": [${targets.joinToString { "\"$it\"" }}], "sourceIds": [$source]}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        return json.readTree(body)["id"].asLong()
    }

    private fun spec(login: OidcLoginRequestPostProcessor, recipe: Long): String =
        json.readTree(mockMvc.get("/api/recipes/$recipe") { with(login) }.andReturn().response.contentAsString).let { "${it["targets"]} ${it["spec"]}" }

    private fun generate(login: OidcLoginRequestPostProcessor, recipe: Long, target: String? = null): ResultActionsDsl =
        mockMvc.post("/api/recipes/$recipe/generations") {
            with(login)
            with(csrf())
            if (target != null) param("target", target)
        }
}
