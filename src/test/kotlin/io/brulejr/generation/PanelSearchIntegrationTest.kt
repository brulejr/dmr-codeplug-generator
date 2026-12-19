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
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 16b: the Zones and Scan lists panels' searches, kept through their changes and in the address (ADR-0051). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class PanelSearchIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice: OidcLoginRequestPostProcessor = TestLogins.operator("alice-$tag").also { login ->
        mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
    }

    /** Made-up repeaters in three sites: zones and scan lists VT Sampleton, VT Burke and NH Testville. */
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Lake,N3CALL,443.5000,448.5000,FM,,100.0,100.0,Burke,VT,US,,\n" +
        "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n"
    private val recipe = recipe()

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
                content = """{"name": "Panels $tag", "targets": ["target-qdmr/qdmr-generic"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        mockMvc.put("/api/recipes/$id/transforms") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """[{"pluginId": "transform-zones"}, {"pluginId": "transform-names"}, {"pluginId": "transform-scan-lists"}]"""
        }.andExpect { status { isOk() } }
        return id
    }

    private fun get(path: String, vararg params: Pair<String, String>): MockHttpServletResponse = mockMvc.get("/recipes/$recipe/codeplug/edit$path") {
        with(alice); header("HX-Request", "true")
        params.forEach { (k, v) -> param(k, v) }
    }.andExpect { status { isOk() } }.andReturn().response

    private fun post(path: String, vararg params: Pair<String, String>): MockHttpServletResponse = mockMvc.post("/recipes/$recipe/codeplug/edit$path") {
        with(alice); with(csrf()); header("HX-Request", "true")
        params.forEach { (k, v) -> param(k, v) }
    }.andExpect { status { isOk() } }.andReturn().response

    /** The zones a Zones body lists, by their name inputs. */
    private fun zones(html: String): List<String> = Regex("aria-label=\"name of zone ([^\"]+)\"").findAll(html).map { it.groupValues[1] }.toList()

    private fun lists(html: String): List<String> = Regex("aria-label=\"name of scan list ([^\"]+)\"").findAll(html).map { it.groupValues[1] }.toList()

    private fun zoneId(name: String): String =
        Regex("aria-label=\"name of zone ${Regex.escape(name)}\"\\s+[^>]*?hx-post=\"[^\"]*/zones/([^/\"]+)/name\"")
            .find(get("/zones").contentAsString)!!.groupValues[1]

    @Test
    fun `each search narrows its panel by name, ignoring case, and says how many of how many`() {
        val all = get("/zones").contentAsString
        zones(all).toSet() shouldBe setOf("VT Sampleton", "VT Burke", "NH Testville")
        all shouldNotContain "id=\"editor-zones-count\""

        val vt = get("/zones", "zq" to "vt").contentAsString
        zones(vt).toSet() shouldBe setOf("VT Sampleton", "VT Burke")
        vt shouldContain "2 of 3 zones"
        vt shouldContain "value=\"vt\""

        val scan = get("/scan-lists", "sq" to "TESTVILLE").contentAsString
        lists(scan) shouldBe listOf("NH Testville")
        scan shouldContain "1 of 3 scan lists"
    }

    @Test
    fun `a rename, a move and a removal answer with the panel still searched`() {
        val renamed = post("/zones/${zoneId("VT Burke")}/name", "name" to "VT Burke Mtn", "zq" to "vt", "zone" to "").contentAsString
        zones(renamed.substringBefore("id=\"editor-grid\"")).toSet() shouldBe setOf("VT Sampleton", "VT Burke Mtn")
        renamed shouldContain "2 of 3 zones"

        val moved = post("/zones/${zoneId("VT Sampleton")}/move", "delta" to "1", "zq" to "vt", "zone" to "").contentAsString
        moved shouldContain "2 of 3 zones"

        val removed = post("/zones/${zoneId("VT Sampleton")}/remove", "zq" to "vt", "zone" to "").contentAsString
        zones(removed.substringBefore("id=\"editor-grid\"")) shouldBe listOf("VT Burke Mtn")
        removed shouldContain "1 of 2 zones"

        val list = Regex("/scan-lists/([^/\"]+)/name").find(get("/scan-lists").contentAsString)!!.groupValues[1]
        post("/scan-lists/$list/name", "name" to "Renamed", "sq" to "nh", "zone" to "").contentAsString shouldContain "of 3 scan lists"
    }

    @Test
    fun `adding a zone or list clears its search and shows it`() {
        val added = post("/zones", "name" to "Favourites", "zq" to "vt", "zone" to "")
        zones(added.contentAsString.substringBefore("id=\"editor-grid\"")).toSet() shouldBe setOf("VT Sampleton", "VT Burke", "NH Testville", "Favourites")
        added.contentAsString shouldNotContain "id=\"editor-zones-count\""
        added.getHeader("HX-Push-Url") shouldBe "/recipes/$recipe/edits"

        val list = post("/scan-lists", "name" to "Spare", "sq" to "nh", "zone" to "", "mode" to "fm")
        lists(list.contentAsString) shouldContain_ "Spare"
        list.getHeader("HX-Push-Url") shouldBe "/recipes/$recipe/edits?mode=fm"
    }

    @Test
    fun `the searches are read from the address, and pushed with the grid's filters`() {
        val page = mockMvc.get("/recipes/$recipe/edits") { with(alice); param("zq", "nh"); param("sq", "vt") }
            .andExpect { status { isOk() } }.andReturn().response.contentAsString
        page shouldContain "/codeplug/edit/zones?zq=nh&amp;sq=vt"
        page shouldContain "/codeplug/edit/scan-lists?zq=nh&amp;sq=vt"

        get("/zones", "zq" to "nh").getHeader("HX-Push-Url") shouldBe "/recipes/$recipe/edits?zq=nh"
        get("/grid", "mode" to "fm", "zq" to "nh").getHeader("HX-Push-Url") shouldBe "/recipes/$recipe/edits?mode=fm&zq=nh"
    }

    private infix fun List<String>.shouldContain_(name: String) = (name in this) shouldBe true
}
