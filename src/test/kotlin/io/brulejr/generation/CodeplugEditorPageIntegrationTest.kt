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
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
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
import java.util.UUID

/** Steps 10b, 10c and 10c2: the codeplug editor page for the common layer, its channels and zones (ADR-0045). */
// A small page of rows, so the grid's paging shows with a few channels.
@SpringBootTest(properties = ["dmr.generation.editor-page-rows=10"])
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CodeplugEditorPageIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice = login("alice-$tag")
    private val bob = login("bob-$tag")
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n"
    private val source = source()
    private val recipe = recipe()
    private val ids: Map<String, String> = json.readTree(
        mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
    )["channels"].toList().associate { it["name"].asString() to it["id"].asString() }
    private val ridge = ids.getValue("Ridge")

    @Test
    fun `the Edits tab lists every channel with editable cells, and the Codeplug card has no Edit`() {
        val page = page(alice)
        page shouldContain "id=\"row-$ridge\""
        page shouldContain "id=\"row-${ids.getValue("TG 9990")}\""
        page shouldContain "name=\"f.name\""
        page shouldContain "hx-post=\"/recipes/$recipe/codeplug/edit/channels/$ridge?zone="
        page shouldContain "/pool/repeaters/"
        // The editor is the recipe's Edits tab, after Targets (ADR-0048, amendment for 13f and 13g).
        page shouldContain Regex("data-tab=\"edits\"\\s+aria-current=\"page\">")
        page shouldContain "id=\"recipe-header\""
        page shouldContain Regex("data-tab=\"targets\".*data-tab=\"edits\".*data-tab=\"sharing\"", RegexOption.DOT_MATCHES_ALL)
        mockMvc.get("/recipes/$recipe/codeplug") { with(alice); header("HX-Request", "true") }
            .andReturn().response.contentAsString shouldNotContain "pencil-square me-1\"></i>Edit</a>"
    }

    @Test
    fun `the old address redirects to the Edits tab, keeping the layer and zone`() {
        mockMvc.get("/recipes/$recipe/codeplug/edit") { with(alice) }.andExpect { redirectedUrl("/recipes/$recipe/edits") }
        mockMvc.get("/recipes/$recipe/codeplug/edit") { with(alice); param("layer", "target-dm32uv-cps/dm32uv"); param("zone", "z 1") }
            .andExpect { redirectedUrl("/recipes/$recipe/edits?layer=target-dm32uv-cps%2Fdm32uv&zone=z+1") }
        mockMvc.get("/recipes/$recipe/codeplug/edit") { with(alice); param("zone", "z") }.andExpect { redirectedUrl("/recipes/$recipe/edits?zone=z") }
    }

    @Test
    fun `a cell saved by htmx changes the edit, and its row comes back marked, with undo`() {
        val row = cell(ridge, "f.name" to "Ridge Top").contentAsString
        row.trim() shouldContainStart "<tr id=\"row-$ridge\""
        row shouldContain "value=\"Ridge Top\""
        row shouldContain "table-warning"
        row shouldContain "/codeplug/edit/channels/$ridge/undo?field=name"
        edits()["channels"][ridge]["name"].asString() shouldBe "Ridge Top"

        // A blank scan list means none.
        cell(ridge, "f.scanList" to "")
        edits()["channels"][ridge].has("scanList") shouldBe true
        edits()["channels"][ridge]["scanList"].isNull shouldBe true
    }

    @Test
    fun `a refused value comes back on its cell, and nothing is saved`() {
        val row = cell(ridge, "f.power" to "turbo").contentAsString
        row shouldContain "is-invalid"
        row shouldContain "is one of min, low, mid, high, max"
        edits()["channels"].isEmpty shouldBe true
    }

    @Test
    fun `undo removes one field's edit, and hide and show keep the row in place`() {
        cell(ridge, "f.name" to "Ridge Top")
        cell(ridge, "f.power" to "low")
        val undone = post("/recipes/$recipe/codeplug/edit/channels/$ridge/undo?field=name").contentAsString
        undone shouldContain "value=\"Ridge\""
        edits()["channels"][ridge].has("name") shouldBe false
        edits()["channels"][ridge]["power"].asString() shouldBe "low"

        val hidden = post("/recipes/$recipe/codeplug/edit/channels/$ridge/hidden?hidden=true").contentAsString
        hidden shouldContain ">hidden<"
        hidden shouldNotContain "name=\"f.name\""
        mockMvc.get("/recipes/$recipe/codeplug/edit/grid") { with(alice); param("zone", "hidden") }
            .andReturn().response.contentAsString.let {
                it shouldContain "id=\"row-$ridge\""
                it shouldNotContain "id=\"row-${ids.getValue("TG 9990")}\""
            }
        post("/recipes/$recipe/codeplug/edit/channels/$ridge/hidden?hidden=false").contentAsString shouldContain "name=\"f.name\""
        edits()["hidden"].isEmpty shouldBe true
    }

    @Test
    fun `zone changes take over the transforms' zones, and a channel new to the pool joins its zone`() {
        val zoneIds = zoneNames().keys.toList()
        val home = zoneIds.first { grid(it).contains("id=\"row-$ridge\"") }

        post("/recipes/$recipe/codeplug/edit/zones/$home/name?zone=&name=Hills").contentAsString shouldContain "value=\"Hills\""
        edits()["zones"].toList().map { it["id"].asString() } shouldContainExactly zoneIds
        post("/recipes/$recipe/codeplug/edit/zones?zone=&name=Spare")
        post("/recipes/$recipe/codeplug/edit/channels/$ridge/zone?zone=&from=$home", "to" to "spare")
        zone("zone-spare") shouldContainExactly listOf(ridge)
        post("/recipes/$recipe/codeplug/edit/channels/$ridge/zone?zone=$home&from=zone-spare", "to" to "Hills")
            .contentAsString shouldContain "/codeplug/edit/channels/$ridge/move?delta=-1"
        // A refused name comes back on the zones panel, and nothing is saved.
        post("/recipes/$recipe/codeplug/edit/zones/zone-spare/name?zone=&name=hills").contentAsString shouldContain "must differ from zone to zone"
        zoneName("zone-spare") shouldBe "Spare"

        // A repeater new at Ridge's site joins the renamed zone, with a warning.
        upload(csv + "repeater,Notch,N3CALL,146.8200,146.2200,FM,,100.0,100.0,Testville,NH,US,,\n")
        val preview = json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice) }.andReturn().response.contentAsString)
        val names = preview["channels"].toList().associate { it["id"].asString() to it["name"].asString() }
        val hills = preview["zones"].toList().single { it["name"].asString() == "Hills" }
        hills["channelIds"].toList().map { names[it.asString()] } shouldContainExactly listOf("Ridge", "Notch")
        preview["entries"].toList().filter { it["code"].asString() == "EDIT_NEW_CHANNEL" }.map { it["severity"].asString() } shouldContainExactly listOf("WARN")

        val notch = preview["channels"].toList().single { it["name"].asString() == "Notch" }["id"].asString()
        post("/recipes/$recipe/codeplug/edit/channels/$notch/move?zone=$home&delta=-1")
        zone(home) shouldContainExactly listOf(notch, ridge)
        post("/recipes/$recipe/codeplug/edit/zones/zone-spare/remove?zone=zone-spare").contentAsString shouldNotContain "zone-spare/name"

        post("/recipes/$recipe/codeplug/edit/zones/undo?zone=").contentAsString shouldNotContain "value=\"Hills\""
        (edits().get("zones")?.isNull ?: true) shouldBe true
    }

    @Test
    fun `sections fold, edits are marked in each, and each section and part has its undo`() {
        val page = page(alice)
        page shouldContain "data-section=\"zones\""
        // The Channels section starts folded (#74); the page remembers it once opened.
        page shouldContain "data-section=\"channels\">"
        // The Zones body loads when its section opens.
        page shouldContain "hx-get=\"/recipes/$recipe/codeplug/edit/zones\" hx-trigger=\"intersect once\""
        page shouldNotContain "aria-label=\"name of zone"
        get("/recipes/$recipe/codeplug/edit/zones") shouldContain "aria-label=\"name of zone"
        page shouldNotContain "Undo channel edits"

        // A saved cell brings the Channels section's "edited" and its undo, out of band.
        cell(ridge, "f.name" to "Ridge Top").contentAsString.let {
            it shouldContain "hx-swap-oob=\"outerHTML:#channels-status\""
            it shouldContain "Undo channel edits"
        }

        val names = zoneNames()
        val home = names.keys.first { grid(it).contains("id=\"row-$ridge\"") }
        val other = names.getValue(names.keys.first { it != home })
        val renamed = post("/recipes/$recipe/codeplug/edit/zones/$home/name?zone=&name=Hills").contentAsString
        renamed shouldContain "aria-label=\"Undo name of zone Hills\""
        renamed shouldNotContain "Undo channels of zone"
        val moved = post("/recipes/$recipe/codeplug/edit/channels/$ridge/zone?zone=&from=$home", "to" to other).contentAsString
        moved shouldContain "Undo channels of zone Hills"
        moved shouldContain "aria-label=\"Undo zone of Ridge Top\""

        post("/recipes/$recipe/codeplug/edit/channels/$ridge/zone/undo?zone=").contentAsString shouldNotContain "Undo zone of Ridge Top"
        zone(home) shouldContain ridge
        post("/recipes/$recipe/codeplug/edit/channels/$ridge/zone?zone=&from=$home", "to" to other)
        post("/recipes/$recipe/codeplug/edit/zones/$home/undo?zone=&field=channels").contentAsString shouldNotContain "Undo channels of zone"
        post("/recipes/$recipe/codeplug/edit/zones/$home/undo?zone=&field=name").contentAsString shouldNotContain "value=\"Hills\""
        zoneName(home) shouldNotBe "Hills"

        // Undoing the channel edits keeps the zones.
        post("/recipes/$recipe/codeplug/edit/channels/undo").getHeader("HX-Redirect") shouldBe "/recipes/$recipe/edits"
        edits()["channels"].isEmpty shouldBe true
        edits()["zones"].isNull shouldBe false
    }

    @Test
    fun `the grid sends a page of rows and fetches the next as it scrolls, and the zone menu is one shared list`() {
        val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n"
        val many = source(header + (1..12).joinToString("") { "repeater,Peak $it,N${it % 10}CALL,146.${600 + it * 15},146.${it * 15},FM,,100.0,100.0,Testville,NH,US,,\n" })
        val big = recipe(many)

        val page = mockMvc.get("/recipes/$big/edits") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        Regex("<tr id=\"row-").findAll(page).count() shouldBe 10
        page shouldContain "hx-get=\"/recipes/$big/codeplug/edit/rows?zone=&offset=10\""
        page shouldContain "hx-trigger=\"revealed\""
        page shouldContain "<datalist id=\"zone-names\">"
        page shouldNotContain "<select name=\"to\""

        val rest = get("/recipes/$big/codeplug/edit/rows?zone=&offset=10")
        Regex("<tr id=\"row-").findAll(rest).count() shouldBe 2
        rest shouldNotContain "editor-more"
    }

    @Test
    fun `a zone typed in a row's zone field must be one of the zones`() {
        val home = zoneNames().keys.first { grid(it).contains("id=\"row-$ridge\"") }
        post("/recipes/$recipe/codeplug/edit/channels/$ridge/zone?zone=&from=$home", "to" to "Nowhere").contentAsString shouldContain
            "\"Nowhere\" is not one of the zones: add it first"
        (edits().get("zones")?.isNull ?: true) shouldBe true
    }

    @Test
    fun `unused edits are listed and deleted, and reset removes every edit`() {
        cell(ridge, "f.name" to "Ridge Top")
        mockMvc.put("/api/recipes/$recipe/codeplug/edits/hidden/ch-0-fm") {
            with(alice); with(csrf()); contentType = MediaType.APPLICATION_JSON; content = """{"hidden": true}"""
        }.andExpect { status { isOk() } }
        page(alice) shouldContain "<code>ch-0-fm</code>"

        post("/recipes/$recipe/codeplug/edit/channels/ch-0-fm/forget").getHeader("HX-Redirect") shouldBe "/recipes/$recipe/edits"
        edits()["hidden"].isEmpty shouldBe true
        page(alice) shouldContain "Reset common edits"

        post("/recipes/$recipe/codeplug/edit/reset").getHeader("HX-Redirect") shouldBe "/recipes/$recipe/edits"
        edits()["channels"].isEmpty shouldBe true
    }

    @Test
    fun `a channel added from the form joins its zone and the grid, refusals come back on their fields, and Remove takes it out`() {
        val zones = zoneNames()
        val home = zones.keys.first { grid(it).contains("id=\"row-$ridge\"") }
        page(alice) shouldContain "id=\"editor-add\""
        // Choosing DMR redraws the form with DMR's fields, keeping what was typed.
        mockMvc.get("/recipes/$recipe/codeplug/edit/added/form") { with(alice); param("kind", "dmr"); param("name", "Hill TS2") }
            .andExpect { status { isOk() } }.andReturn().response.contentAsString.let {
            it shouldContain "name=\"talkgroup\""
            it shouldContain "value=\"Hill TS2\""
            it shouldNotContain "name=\"bandwidth\""
        }

        val refused = post("/recipes/$recipe/codeplug/edit/added", "kind" to "fm", "name" to "Calling", "rxMhz" to "lots").contentAsString
        refused shouldContain "is-invalid"
        refused shouldContain "must be in MHz, such as 448.575"
        refused shouldContain "value=\"Calling\""
        post("/recipes/$recipe/codeplug/edit/added", "kind" to "fm", "name" to "Calling", "rxMhz" to "146.52", "addTo" to "Nowhere")
            .contentAsString shouldContain "is not one of the zones"
        edits()["added"].toList().shouldBeEmpty()

        val added = post(
            "/recipes/$recipe/codeplug/edit/added",
            "zone" to home, "kind" to "fm", "name" to "Calling", "rxMhz" to "146.52", "addTo" to zones.getValue(home).lowercase(),
        ).contentAsString
        added shouldContain "Added Calling."
        added shouldContain "hx-swap-oob=\"outerHTML:#editor-grid\""
        added shouldContain "id=\"row-hand-1\""
        added shouldContain "1 added"
        json.readTree(get("/api/recipes/$recipe/codeplug"))["zones"].toList().single { it["id"].asString() == home }["channelIds"]
            .toList().map { it.asString() } shouldContain "hand-1"
        grid(home).let {
            it shouldContain "name=\"f.rxMhz\""
            it shouldContain ">added<"
            it shouldContain "/codeplug/edit/added/hand-1/remove"
        }
        // Its frequencies are its own, so they are edited in the grid.
        cell("hand-1", "f.txMhz" to "146.55").contentAsString shouldContain "value=\"146.550\""

        post("/recipes/$recipe/codeplug/edit/added/hand-1/remove?zone=").contentAsString shouldContain "id=\"editor-zones\""
        edits()["added"].toList().shouldBeEmpty()
        grid("") shouldNotContain "id=\"row-hand-1\""
    }

    @Test
    fun `a viewer of a shared recipe gets the page without inputs, and a 404 for every change`() {
        cell(ridge, "f.name" to "Ridge Top")
        mockMvc.put("/api/recipes/$recipe/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        mockMvc.put("/api/sources/$source/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }

        val page = page(bob)
        page shouldContain "read-only"
        page shouldContain "Ridge Top"
        page shouldNotContain "name=\"f."
        page shouldNotContain "Reset common edits"
        page shouldNotContain "id=\"editor-add\""
        listOf(
            "/recipes/$recipe/codeplug/edit/channels/$ridge?f.name=Bob",
            "/recipes/$recipe/codeplug/edit/channels/$ridge/undo?field=name",
            "/recipes/$recipe/codeplug/edit/channels/$ridge/hidden?hidden=true",
            "/recipes/$recipe/codeplug/edit/channels/$ridge/forget",
            "/recipes/$recipe/codeplug/edit/reset",
            "/recipes/$recipe/codeplug/edit/zones?name=Bob",
            "/recipes/$recipe/codeplug/edit/zones/undo",
            "/recipes/$recipe/codeplug/edit/channels/$ridge/zone?to=",
            "/recipes/$recipe/codeplug/edit/channels/$ridge/zone/undo",
            "/recipes/$recipe/codeplug/edit/channels/undo",
            "/recipes/$recipe/codeplug/edit/added?kind=fm&name=Bob&rxMhz=146.52",
            "/recipes/$recipe/codeplug/edit/added/hand-1/remove",
        ).forEach { path ->
            mockMvc.post(path) { with(bob); with(csrf()); header("HX-Request", "true") }.andExpect { status { isNotFound() } }
        }
        edits()["channels"][ridge]["name"].asString() shouldBe "Ridge Top"
        mockMvc.get("/recipes/$recipe/edits") { with(login("eve-$tag")) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `the layer tabs open a radio's layer, whose requests carry it and save to it alone`() {
        val radio = "target-dm32uv-cps/dm32uv"
        val radioPath = "/recipes/$recipe/edits?layer=target-dm32uv-cps%2Fdm32uv"
        page(alice) shouldContain "href=\"$radioPath\""

        val page = mockMvc.get("/recipes/$recipe/edits") { with(alice); param("layer", radio) }
            .andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "aria-current=\"page\""
        page shouldNotContain "badge text-bg-warning ms-1\">edited"
        mockMvc.get("/recipes/$recipe/codeplug") { with(alice); header("HX-Request", "true") }
            .andReturn().response.contentAsString shouldNotContain "Hand edits in"
        page shouldContain "after the common edits and its fit"
        page shouldContain "channel names of 16 characters"
        Regex("hx-vals:inherited=\"([^\"]*)\"").find(page)!!.groupValues[1] shouldContain radio

        // The save marks the radio's tab, out of band, and leaves Common's unmarked.
        val saved = post("/recipes/$recipe/codeplug/edit/channels/$ridge", "layer" to radio, "f.name" to "Ridge DM").contentAsString
        val tabs = saved.substring(saved.indexOf("id=\"editor-tabs\""))
        tabs shouldContain "hx-swap-oob=\"outerHTML:#editor-tabs\""
        Regex("Baofeng DM-32UV\\s*<span class=\"badge text-bg-warning ms-1\">edited").containsMatchIn(tabs) shouldBe true
        Regex("Common\\s*<span class=\"badge").containsMatchIn(tabs) shouldBe false
        // Reset sits with the layer and resets it alone.
        tabs shouldContain "Reset Baofeng DM-32UV edits"
        tabs shouldNotContain "Reset common edits"
        edits()["channels"].isEmpty shouldBe true
        json.readTree(
            mockMvc.get("/api/recipes/$recipe/codeplug/edits") { with(alice); param("layer", radio) }.andReturn().response.contentAsString,
        )["channels"][ridge]["name"].asString() shouldBe "Ridge DM"

        // Past the radio's 16 characters: refused on its cell, naming the limit.
        val row = post("/recipes/$recipe/codeplug/edit/channels/$ridge", "layer" to radio, "f.name" to "Ridge Top Of The Hill").contentAsString
        row shouldContain "is-invalid"
        row shouldContain "16 characters"

        cell(ridge, "f.power" to "low")
        post("/recipes/$recipe/codeplug/edit/reset", "layer" to radio).getHeader("HX-Redirect") shouldBe radioPath
        edits()["channels"][ridge]["power"].asString() shouldBe "low"
        post("/recipes/$recipe/codeplug/edit/channels/$ridge", "layer" to radio, "f.name" to "Ridge DM")

        // The Codeplug card tells of the edits, and its radio view leads to that radio's layer on Edits.
        val card = mockMvc.get("/recipes/$recipe/codeplug") { with(alice); header("HX-Request", "true"); param("view", radio) }
            .andReturn().response.contentAsString
        card shouldContain "href=\"$radioPath\""
        card shouldContain "Hand edits in"
        card shouldContain "This view shows them."
        card shouldContain "Baofeng DM-32UV (edited)"
        mockMvc.get("/recipes/$recipe/codeplug") { with(alice); header("HX-Request", "true") }
            .andReturn().response.contentAsString shouldContain "This view shows those of the common layer."
    }

    @Test
    fun `radio settings save by htmx at each level, come back marked with undo, and show in the radio views`() {
        val radio = "target-dm32uv-cps/dm32uv"
        page(alice) shouldNotContain "Radio settings"
        mockMvc.get("/recipes/$recipe/edits") { with(alice); param("layer", radio) }
            .andExpect { status { isOk() } }.andReturn().response.contentAsString shouldContain "Radio settings"

        // The radio's own value: the zones and grid come back, the radio's section and its status out of band.
        val radioSaved = post("/recipes/$recipe/codeplug/edit/settings/radio", "layer" to radio, "s.squelch" to "5").contentAsString
        radioSaved shouldContain "outerHTML:#editor-radio-settings"
        val status = radioSaved.substring(radioSaved.indexOf("id=\"radio-settings-status\""))
        status.substringBefore("</span>\n") shouldContain "edited"
        radioSaved shouldContain "aria-label=\"Undo Squelch level of the radio\""

        // A zone's, kept open after its change, over the radio's.
        val preview = json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", radio) }.andReturn().response.contentAsString)
        val zoneId = preview["zones"].toList().first { z -> z["channelIds"].toList().any { it.asString() == ridge } }["id"].asString()
        val zoneSaved = post("/recipes/$recipe/codeplug/edit/settings/zones/$zoneId", "layer" to radio, "s.rxOnly" to "true").contentAsString
        zoneSaved shouldContain "<details class=\"ms-2\" open"
        zoneSaved shouldContain "badge text-bg-warning fw-normal\">RX only: on"

        // A channel's own value is marked apart from the inherited ones, with its undo.
        val row = post("/recipes/$recipe/codeplug/edit/channels/$ridge/settings", "layer" to radio, "s.power" to "middle").contentAsString
        row shouldContain "badge text-bg-warning fw-normal me-1\">Power: Middle"
        row shouldContain "text-body-secondary text-nowrap me-1\">RX only: on"
        row shouldContain "text-body-secondary text-nowrap me-1\">Squelch level: 5"
        row shouldContain "aria-label=\"Undo Power of Ridge\""
        row shouldContain "<details open"
        val refused = post("/recipes/$recipe/codeplug/edit/channels/$ridge/settings", "layer" to radio, "s.squelch" to "12").contentAsString
        refused shouldContain "is-invalid"
        refused shouldContain "at most 9"

        // The radio view shows the effective settings; the common view has none.
        val ridgeView = json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", radio) }.andReturn().response.contentAsString)["channels"]
            .toList().single { it["id"].asString() == ridge }["settings"]
        listOf(ridgeView["Power"].asString(), ridgeView["RX only"].asString(), ridgeView["Squelch level"].asString()) shouldBe listOf("Middle", "on", "5")
        json.readTree(get("/api/recipes/$recipe/codeplug"))["channels"].toList().all { it["settings"].isNull } shouldBe true
        mockMvc.get("/recipes/$recipe/codeplug") { with(alice); header("HX-Request", "true"); param("view", radio) }
            .andReturn().response.contentAsString shouldContain "<th>Settings</th>"
        mockMvc.get("/recipes/$recipe/codeplug") { with(alice); header("HX-Request", "true") }
            .andReturn().response.contentAsString shouldNotContain "<th>Settings</th>"

        // Blank inherits again; the common layer's tab has no settings and refuses them.
        post("/recipes/$recipe/codeplug/edit/channels/$ridge/settings", "layer" to radio, "s.power" to "")
        json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug/edits") { with(alice); param("layer", radio) }.andReturn().response.contentAsString)["settings"]
            .isEmpty shouldBe true
        mockMvc.post("/recipes/$recipe/codeplug/edit/settings/radio") {
            with(alice); with(csrf()); header("HX-Request", "true"); param("s.squelch", "5")
        }.andExpect { status { isNotFound() } }
    }

    private infix fun String.shouldContainStart(prefix: String) = startsWith(prefix) shouldBe true

    private fun page(login: OidcLoginRequestPostProcessor): String =
        mockMvc.get("/recipes/$recipe/edits") { with(login) }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    private fun cell(channelId: String, vararg fields: Pair<String, String>): MockHttpServletResponse =
        mockMvc.post("/recipes/$recipe/codeplug/edit/channels/$channelId") {
            with(alice); with(csrf()); header("HX-Request", "true")
            fields.forEach { (key, value) -> param(key, value) }
        }.andExpect { status { isOk() } }.andReturn().response

    private fun post(path: String, vararg params: Pair<String, String>): MockHttpServletResponse =
        mockMvc.post(path) {
            with(alice); with(csrf()); header("HX-Request", "true")
            params.forEach { (key, value) -> param(key, value) }
        }.andExpect { status { isOk() } }.andReturn().response

    private fun get(path: String): String =
        mockMvc.get(path) { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    /** The transforms' zones of the recipe's codeplug: name by id. */
    private fun zoneNames(): Map<String, String> =
        json.readTree(get("/api/recipes/$recipe/codeplug"))["zones"].toList().associate { it["id"].asString() to it["name"].asString() }

    private fun grid(zone: String): String =
        mockMvc.get("/recipes/$recipe/codeplug/edit/grid") { with(alice); param("zone", zone) }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    private fun zone(id: String): List<String> = edits()["zones"].toList().single { it["id"].asString() == id }["channelIds"].toList().map { it.asString() }

    private fun zoneName(id: String): String = edits()["zones"].toList().single { it["id"].asString() == id }["name"].asString()

    private fun edits(): JsonNode =
        json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug/edits") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    private fun login(name: String): OidcLoginRequestPostProcessor =
        TestLogins.operator(name).also { login ->
            mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
        }

    private fun source(rows: String = csv): Long {
        val id = json.readTree(
            mockMvc.post("/api/sources") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up $tag ${rows.length}", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        upload(rows, id)
        return id
    }

    private fun upload(content: String, id: Long = source) {
        mockMvc.multipart("/api/sources/$id/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", content.toByteArray()))
            with(alice); with(csrf())
        }.andExpect { status { isCreated() } }
    }

    private fun recipe(sourceId: Long = source): Long = json.readTree(
        mockMvc.post("/api/recipes") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Editor $tag $sourceId", "targets": ["target-dm32uv-cps/dm32uv"], "sourceIds": [$sourceId]}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
    )["id"].asLong()
}
