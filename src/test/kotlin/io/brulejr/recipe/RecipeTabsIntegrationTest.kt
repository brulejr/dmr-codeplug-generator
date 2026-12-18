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
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 13a: the recipe page in tabs, each its own URL, and the short new-recipe page (ADR-0048). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class, BaseFileTargetConfiguration::class)
class RecipeTabsIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val baseTarget = "${BaseFileTarget.ID}/${BaseFileTarget.PROFILE}"
    private val generic = "target-qdmr/qdmr-generic"
    private val dm32uv = "target-dm32uv-cps/dm32uv"

    /** Each tab, by the label on its link, and a mark only its own content carries. */
    private val tabs = mapOf(
        "overview" to Tab("", "Overview", "id=\"recipe-target-runs\""),
        "selection" to Tab("/selection", "Sources", "id=\"recipe-form\""),
        "filters" to Tab("/filters", "Filters", "id=\"recipe-filters-form\""),
        "transforms" to Tab("/transforms", "Transforms", "id=\"recipe-transforms\""),
        "targets" to Tab("/targets", "Targets", "id=\"recipe-target-settings\""),
        "edits" to Tab("/edits", "Edits", "id=\"recipe-edits-intro\""),
        "sharing" to Tab("/sharing", "Sharing", "id=\"recipe-sharing\""),
    )

    private data class Tab(val path: String, val label: String, val mark: String)

    private fun user(): OidcLoginRequestPostProcessor = TestLogins.operator("user-${UUID.randomUUID()}")

    private fun recipe(login: OidcLoginRequestPostProcessor, name: String = "Tabs ${UUID.randomUUID()}"): Long = json.readTree(
        mockMvc.post("/api/recipes") {
            with(login)
            with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "$name", "targets": ["$generic", "$baseTarget"], "includeSimplex": true}"""
        }.andReturn().response.contentAsString,
    )["id"].asLong()

    private fun page(login: OidcLoginRequestPostProcessor, path: String): String =
        mockMvc.get(path) { with(login) }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    @Test
    fun `each tab is its own URL, marked current, holding only its own content`() {
        val alice = user()
        val name = "Tabs ${UUID.randomUUID()}"
        val id = recipe(alice, name)

        tabs.forEach { (key, tab) ->
            val html = page(alice, "/recipes/$id${tab.path}")
            html shouldContain "<h1 id=\"recipe-name\">$name</h1>"
            html shouldContain "Any radio qdmr supports"
            html shouldContain "Base-file radio"
            // Every tab's link is there; only this one is current.
            tabs.values.forEach { other -> html shouldContain "href=\"/recipes/$id${other.path}\" data-tab=\"" }
            Regex("data-tab=\"[a-z]+\"\\s+aria-current=\"page\"").findAll(html).count() shouldBe 1
            html shouldContain Regex("data-tab=\"$key\"\\s+aria-current=\"page\">")
            tabs.forEach { (otherKey, other) -> if (otherKey == key) html shouldContain other.mark else html shouldNotContain other.mark }
        }
    }

    @Test
    fun `only Overview and Transforms build the Codeplug`() {
        val alice = user()
        val id = recipe(alice)

        tabs.forEach { (key, tab) ->
            val html = page(alice, "/recipes/$id${tab.path}")
            if (key == "overview" || key == "transforms") {
                html shouldContain "id=\"codeplug-preview\" hx-get=\"/recipes/$id/codeplug\""
            } else {
                html shouldNotContain "codeplug-preview"
            }
        }
        // Overview and Selection give the selection's counts; Targets and Sharing don't select from the pool.
        page(alice, "/recipes/$id") shouldContain "repeaters and"
        page(alice, "/recipes/$id/selection") shouldContain "id=\"recipe-selection-counts\""
        page(alice, "/recipes/$id/targets") shouldNotContain "recipe-selection-counts"
        page(alice, "/recipes/$id/sharing") shouldNotContain "recipe-selection-counts"
    }

    @Test
    fun `the recipe's own URL is still the recipe, on Overview`() {
        val alice = user()
        val id = recipe(alice)

        val html = page(alice, "/recipes/$id")
        html shouldContain Regex("data-tab=\"overview\"\\s+aria-current=\"page\">")
        html shouldContain "Generate"
    }

    @Test
    fun `each action answers on its own tab`() {
        val alice = user()
        val id = recipe(alice)

        // The Selection form: saved, the form again saying so (step 13b), or back to Selection without htmx; refused,
        // the form again.
        mockMvc.post("/recipes/$id") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("name", "Renamed ${UUID.randomUUID()}")
            param("targets", generic)
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString shouldContain "data-save-bar-saved"
        mockMvc.post("/recipes/$id") {
            with(alice)
            with(csrf())
            param("name", "Renamed again")
            param("targets", generic)
        }.andExpect { redirectedUrl("/recipes/$id/selection") }
        val refused = mockMvc.post("/recipes/$id") {
            with(alice)
            with(csrf())
            param("name", "")
            param("targets", generic)
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        refused shouldContain Regex("data-tab=\"selection\"\\s+aria-current=\"page\">")
        refused shouldContain "is-invalid"

        // The target list, on Targets (step 13d): saved at once, answering with the tab's content.
        mockMvc.post("/recipes/$id/targets") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("op", "remove")
            param("index", "1")
        }.andReturn().response.contentAsString shouldContain "id=\"recipe-targets-tab\""

        // Transforms.
        mockMvc.post("/recipes/$id/transforms") {
            with(alice)
            with(csrf())
            param("op", "add")
            param("addTransform", "transform-names")
        }.andExpect { redirectedUrl("/recipes/$id/transforms") }
        mockMvc.post("/recipes/$id/transforms/0") {
            with(alice)
            with(csrf())
            param("param.template", "{city} {tg}")
        }.andExpect { redirectedUrl("/recipes/$id/transforms") }

        // Targets, with the base-file target back on the recipe.
        mockMvc.post("/recipes/$id/targets") {
            with(alice)
            with(csrf())
            param("op", "add")
            param("addTarget", baseTarget)
        }.andExpect { redirectedUrl("/recipes/$id/targets") }
        mockMvc.post("/recipes/$id/target-settings") {
            with(alice)
            with(csrf())
            param("target", baseTarget)
            param("param.label", "UPPER")
        }.andExpect { redirectedUrl("/recipes/$id/targets?target=$baseTarget") }
        val badLabel = mockMvc.post("/recipes/$id/target-settings") {
            with(alice)
            with(csrf())
            param("target", baseTarget)
            param("param.label", "lower")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        badLabel shouldContain Regex("data-tab=\"targets\"\\s+aria-current=\"page\">")
        badLabel shouldContain "is not in the expected format"
        mockMvc.post("/recipes/$id/target-files/delete") {
            with(alice)
            with(csrf())
            param("target", baseTarget)
            param("key", "base")
        }.andExpect { redirectedUrl("/recipes/$id/targets?target=$baseTarget") }

        // Sharing answers with its card.
        mockMvc.post("/recipes/$id/shares") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("username", "nobody-${UUID.randomUUID()}")
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString shouldContain "id=\"recipe-sharing\""
    }

    @Test
    fun `the list has New recipe and no form, with what each recipe is and how it last went`() {
        val alice = user()
        mockMvc.post("/profile") { with(alice); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
        val bare = "Bare ${UUID.randomUUID()}"
        recipe(alice, bare)
        val busy = "Busy ${UUID.randomUUID()}"
        val id = json.readTree(
            mockMvc.post("/api/recipes") {
                with(alice)
                with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "$busy", "targets": ["$generic", "$baseTarget", "$dm32uv"], "regions": "VT, NH",
                    "networks": "BrandMeister", "modes": ["DMR"], "includeSimplex": false, "contactsEnabled": true, "contactCountries": "US",
                    "contactLimit": "5000"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.put("/api/recipes/$id/transforms") {
            with(alice); with(csrf()); contentType = MediaType.APPLICATION_JSON
            content = """[{"pluginId": "transform-names", "params": {}}]"""
        }.andExpect { status { isOk() } }
        val bob = "bob-${UUID.randomUUID()}"
        page(TestLogins.operator(bob), "/recipes")
        mockMvc.put("/api/recipes/$id/shares/user-$bob") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        mockMvc.put("/api/recipes/$id/codeplug/edits/settings/radio") {
            with(alice); with(csrf()); param("layer", dm32uv)
            contentType = MediaType.APPLICATION_JSON; content = """{"squelch": "5"}"""
        }.andExpect { status { isOk() } }
        val run = mockMvc.post("/recipes/$id/generations") { with(alice); with(csrf()); header("HX-Request", "true"); param("target", generic) }
            .andReturn().response.getHeader("HX-Redirect")!!.substringAfterLast('/').toLong()
        val status = finished(alice, run)

        val list = page(alice, "/recipes")
        list shouldContain "href=\"/recipes/new\""
        list shouldNotContain "id=\"recipe-form\""
        val bareRow = row(list, bare)
        bareRow shouldContain Regex("<li>[^<]*Any radio qdmr supports\\s*</li>")
        bareRow shouldContain "No Base file uploaded"
        bareRow shouldContain "Everywhere"
        bareRow shouldContain "Zones → Channels → Scan lists → Order"
        bareRow shouldContain "Never"
        bareRow shouldNotContain "bi-people"
        bareRow shouldNotContain "edited</span>"

        val busyRow = row(list, busy)
        busyRow shouldContain "VT, NH · BrandMeister · DMR only · no simplex"
        busyRow shouldContain "Channels · contacts US (max 5,000)"
        busyRow shouldContain "<i class=\"bi bi-people me-1\"></i>1</span>"
        busyRow shouldContain "edited</span>"
        busyRow shouldContain "href=\"/generations/$run\""
        // Whatever the run's outcome (an empty pool may fail it), the list says which.
        busyRow shouldContain if (status == "SUCCEEDED") "bi-check-circle-fill" else "bi-x-circle-fill me-1\"></i>Failed"
    }

    /** The list's row for the recipe named [name]. */
    private fun row(list: String, name: String): String = list.substringAfter(">$name</a>").substringBefore("</tr>")

    private fun finished(login: OidcLoginRequestPostProcessor, runId: Long): String {
        repeat(100) {
            val status = json.readTree(mockMvc.get("/api/generations/$runId") { with(login) }.andReturn().response.contentAsString)["status"].asString()
            if (status !in setOf("QUEUED", "RUNNING")) return status
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }

    @Test
    fun `the recipe's header lists its targets as bullets`() {
        val alice = user()
        val id = recipe(alice)

        page(alice, "/recipes/$id/sharing") shouldContain
            Regex("<ul class=\"lead-text mb-0 ps-3\" id=\"recipe-targets-list\"><li>[^<]*Any radio qdmr supports</li><li>[^<]*Base-file radio</li></ul>")
    }

    @Test
    fun `New recipe asks only for a name and targets, then opens Selection`() {
        val alice = user()

        val form = page(alice, "/recipes/new")
        form shouldContain "name=\"name\""
        form shouldContain "name=\"targets\" value=\""
        form shouldNotContain "name=\"sourceIds\""
        form shouldNotContain "name=\"country\""
        form shouldContain "href=\"/recipes\" class=\"btn btn-outline-secondary\">Cancel</a>"

        val name = "New ${UUID.randomUUID()}"
        val to = mockMvc.post("/recipes") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("name", name)
            param("targets", generic)
        }.andExpect { status { isOk() } }.andReturn().response.getHeader("HX-Redirect")!!
        to shouldContain Regex("^/recipes/\\d+/selection\\?created=true$")
        val id = to.substringAfter("/recipes/").substringBefore('/').toLong()

        // The rest starts from a new recipe's defaults.
        val spec = json.readTree(mockMvc.get("/api/recipes/$id") { with(alice) }.andReturn().response.contentAsString)["spec"]
        spec["selection"]["includeManual"].asBoolean() shouldBe true
        spec["selection"]["includeSimplex"].asBoolean() shouldBe true

        val selection = page(alice, to)
        selection shouldContain "id=\"recipe-created\""
        selection shouldContain Regex("data-tab=\"selection\"\\s+aria-current=\"page\">")
        page(alice, "/recipes/$id/selection") shouldNotContain "id=\"recipe-created\""

        // A missing name gives the form back; nothing is created.
        val before = page(alice, "/recipes")
        val refused = mockMvc.post("/recipes") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("name", "")
            param("targets", generic)
        }.andExpect { status { isOk() } }.andReturn().response
        refused.getHeader("HX-Redirect") shouldBe null
        refused.contentAsString shouldContain "is-invalid"
        refused.contentAsString shouldNotContain "name=\"sourceIds\""
        Regex("data-href=").findAll(page(alice, "/recipes")).count() shouldBe Regex("data-href=").findAll(before).count()

        // The target buttons give the short form back.
        mockMvc.post("/recipes/targets") {
            with(alice)
            with(csrf())
            header("HX-Request", "true")
            param("name", "Draft")
            param("targets", generic)
            param("op", "add")
            param("addTarget", baseTarget)
        }.andReturn().response.contentAsString.let {
            it shouldContain "value=\"$baseTarget\""
            it shouldNotContain "name=\"sourceIds\""
        }
    }

    @Test
    fun `a setting's help ends in one full stop`() {
        val alice = user()
        val id = recipe(alice)

        // qdmr's mic gain help ends in a full stop of its own; the page adds none after it.
        val html = page(alice, "/recipes/$id/targets?target=$generic")
        html shouldContain "Unset, 3.</div>"
        html shouldNotContain "..</div>"
        // So does a file's: the GD-168's base export help ends in one too.
        val gd168 = "target-anytone-cps/gd168"
        val withFile = json.readTree(
            mockMvc.post("/api/recipes") {
                with(alice); with(csrf()); contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Help ${UUID.randomUUID()}", "targets": ["$gd168"]}"""
            }.andReturn().response.contentAsString,
        )["id"].asLong()
        val files = page(alice, "/recipes/$withFile/targets?target=$gd168")
        files shouldContain "replace their own. Up to"
        files shouldNotContain Regex("\\.\\. Up to")
    }

    @Test
    fun `another user's recipe is not found on any tab`() {
        val alice = user()
        val mallory = user()
        val id = recipe(alice)

        tabs.values.forEach { tab -> mockMvc.get("/recipes/$id${tab.path}") { with(mallory) }.andExpect { status { isNotFound() } } }
    }
}
