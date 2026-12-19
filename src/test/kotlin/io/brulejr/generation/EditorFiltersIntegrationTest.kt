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
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 16a: the editor grid's filters, carried by every change and kept in the Edits tab's address (ADR-0051). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class EditorFiltersIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice: OidcLoginRequestPostProcessor = TestLogins.operator("alice-$tag").also { login ->
        mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
    }
    private val dm32uv = "target-dm32uv-cps/dm32uv"

    /** A DMR repeater and an FM UHF one in VT, two FM VHF ones in NH; made-up callsigns. */
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Lake,N3CALL,443.5000,448.5000,FM,,100.0,100.0,Burke,VT,US,,\n" +
        "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n" +
        "repeater,Peak,N2CALL,147.3000,147.9000,FM,,100.0,100.0,Testville,NH,US,,\n"
    private val recipe = recipe()
    private val ids: Map<String, String> = json.readTree(
        mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", "common") }.andReturn().response.contentAsString,
    )["channels"].toList().associate { it["name"].asString() to it["id"].asString() }
    private val names = ids.entries.associate { (name, id) -> id to name }

    private fun recipe(): Long {
        val source = json.readTree(
            mockMvc.post("/api/sources") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up $tag", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.multipart("/api/sources/$source/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", csv.toByteArray()))
            with(alice); with(csrf())
        }.andExpect { status { isCreated() } }
        val id = json.readTree(
            mockMvc.post("/api/recipes") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Filters $tag", "targets": ["$dm32uv"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.put("/api/recipes/$id/transforms") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """[{"pluginId": "transform-zones"}, {"pluginId": "transform-names"}, {"pluginId": "transform-scan-lists"}]"""
        }.andExpect { status { isOk() } }
        return id
    }

    private fun gridResponse(vararg params: Pair<String, String>): MockHttpServletResponse =
        mockMvc.get("/recipes/$recipe/codeplug/edit/grid") {
            with(alice); header("HX-Request", "true")
            params.forEach { (k, v) -> param(k, v) }
        }.andExpect { status { isOk() } }.andReturn().response

    private fun grid(vararg params: Pair<String, String>): String = gridResponse(*params).contentAsString

    /** The names of the rows [html] shows, in order. */
    private fun shown(html: String): List<String> = Regex("id=\"row-([^\"]+)\"").findAll(html).map { names[it.groupValues[1]] ?: it.groupValues[1] }.toList()

    private fun shown(vararg params: Pair<String, String>): List<String> = shown(grid(*params))

    private fun post(path: String, vararg params: Pair<String, String>): String = mockMvc.post(path) {
        with(alice); with(csrf()); header("HX-Request", "true")
        params.forEach { (k, v) -> param(k, v) }
    }.andExpect { status { isOk() } }.andReturn().response.contentAsString

    private fun zoneId(name: String): String = Regex("<option value=\"([^\"]+)\"[^>]*>${Regex.escape(name)}</option>").find(grid())!!.groupValues[1]

    @Test
    fun `each filter narrows the grid, and they combine with each other and the Show menu`() {
        shown() shouldContainExactlyInAnyOrder listOf("TG 9990", "Lake", "Ridge", "Peak")
        shown("mode" to "fm") shouldContainExactlyInAnyOrder listOf("Lake", "Ridge", "Peak")
        shown("mode" to "dmr") shouldContainExactly listOf("TG 9990")
        shown("region" to "VT") shouldContainExactlyInAnyOrder listOf("TG 9990", "Lake")
        shown("band" to "VHF") shouldContainExactlyInAnyOrder listOf("Ridge", "Peak")
        shown("region" to "vt", "mode" to "fm", "band" to "UHF") shouldContainExactly listOf("Lake")
        shown("zone" to zoneId("NH Testville"), "band" to "UHF") shouldBe emptyList()
        grid("region" to "NH") shouldContain "2 of 4 channels"
    }

    @Test
    fun `the search finds a channel by name, callsign, city, talkgroup, zone and scan list, ignoring case`() {
        shown("q" to "rIdGe") shouldContainExactly listOf("Ridge")
        shown("q" to "n2call") shouldContainExactly listOf("Peak")
        shown("q" to "burke") shouldContainExactly listOf("Lake")
        shown("q" to "9990") shouldContainExactly listOf("TG 9990")
        shown("q" to "testville") shouldContainExactlyInAnyOrder listOf("Ridge", "Peak")
        mockMvc.put("/api/recipes/$recipe/codeplug/edits/scan-lists") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"scanLists": [{"id": "scan-favs", "name": "Favourites", "channelIds": ["${ids.getValue("Lake")}"]}]}"""
        }.andExpect { status { isOk() } }
        shown("q" to "favou") shouldContainExactly listOf("Lake")
    }

    @Test
    fun `the region menu offers the channels' regions and none, and status picks edited, added and hidden channels`() {
        val menu = grid()
        menu shouldContain "<option value=\"NH\""
        menu shouldContain "<option value=\"VT\""
        menu shouldNotContain "No region"

        mockMvc.post("/api/recipes/$recipe/codeplug/edits/channels") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"kind": "fm", "name": "Calling", "rxMhz": "146.52"}"""
        }.andExpect { status { isCreated() } }
        val added = grid()
        added shouldContain "No region"
        shown("region" to "none").size shouldBe 1
        shown("status" to "added").size shouldBe 1

        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/${ids.getValue("Ridge")}") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Ridge Top"}"""
        }.andExpect { status { isOk() } }
        post("/recipes/$recipe/codeplug/edit/channels/${ids.getValue("Peak")}/hidden?hidden=true&zone=")
        shown("status" to "edited") shouldContainExactlyInAnyOrder listOf("Ridge", "Peak")
        shown("status" to "hidden") shouldContainExactly listOf("Peak")
        shown("zone" to "hidden") shouldContainExactly listOf("Peak")
    }

    @Test
    fun `a save, a move and an undo answer with the grid as filtered`() {
        val ridge = ids.getValue("Ridge")
        val row = post("/recipes/$recipe/codeplug/edit/channels/$ridge?zone=&mode=fm&q=ri", "f.name" to "Ridge Top")
        row shouldContain "/codeplug/edit/channels/$ridge/undo?field=name&zone=&amp;q=ri&amp;mode=fm"

        val renamed = post("/recipes/$recipe/codeplug/edit/zones/${zoneId("NH Testville")}/name", "name" to "Hills", "zone" to "", "mode" to "fm")
        shown(renamed.substringAfter("id=\"editor-grid\"")) shouldContainExactlyInAnyOrder listOf("Lake", "Ridge", "Peak")
        renamed shouldContain "3 of 4 channels"

        val undone = post("/recipes/$recipe/codeplug/edit/channels/$ridge/undo?field=name&zone=&mode=dmr")
        undone shouldContain "zone=&amp;mode=dmr"
    }

    @Test
    fun `the Edits tab shows the filters in its address, a filter change pushes the address, and layers keep them but the zone`() {
        val page = mockMvc.get("/recipes/$recipe/edits") { with(alice); param("mode", "fm"); param("q", "ri") }
            .andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "<option value=\"fm\" selected"
        page shouldContain "value=\"ri\""
        shown(page) shouldContainExactly listOf("Ridge")

        gridResponse("mode" to "fm", "region" to "NH").getHeader("HX-Push-Url") shouldBe "/recipes/$recipe/edits?region=NH&mode=fm"
        gridResponse().getHeader("HX-Push-Url") shouldBe "/recipes/$recipe/edits"

        val zone = zoneId("NH Testville")
        val zoned = mockMvc.get("/recipes/$recipe/edits") { with(alice); param("zone", zone); param("mode", "fm") }
            .andExpect { status { isOk() } }.andReturn().response.contentAsString
        zoned shouldContain "href=\"/recipes/$recipe/edits?layer=target-dm32uv-cps%2Fdm32uv&amp;mode=fm\""
        zoned shouldContain "href=\"/recipes/$recipe/edits?mode=fm\""
    }

    @Test
    fun `channels move up and down only when the zone is the only filter`() {
        val zone = zoneId("NH Testville")
        grid("zone" to zone) shouldContain "aria-label=\"Move Ridge up\""
        grid("zone" to zone, "mode" to "fm") shouldNotContain "aria-label=\"Move Ridge up\""
        grid("zone" to zone, "q" to "e") shouldNotContain "aria-label=\"Move Ridge up\""
    }
}
