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
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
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
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/** Steps 10a, 10c and 10d: a recipe's common codeplug edits, replayed over the pool (ADR-0045). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CodeplugEditIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice = login("alice-$tag")
    private val bob = login("bob-$tag")
    private val radio = "target-dm32uv-cps/dm32uv"
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Ridge,N1CALL,146.6400,146.0400,FM,,100.0,100.0,Testville,NH,US,,\n" +
        "repeater,Valley,N2CALL,146.7000,146.1000,FM,,100.0,100.0,Testville,NH,US,,\n"
    private val source = source()
    private val recipe = recipe()

    /** The channel ids of the recipe's codeplug by name, as the common view shows them before any edit. */
    private val ids: Map<String, String> = preview(alice)["channels"].toList().associate { it["name"].asString() to it["id"].asString() }

    @Test
    fun `field edits and hidden channels show in the common and radio views and in the generated files`() {
        patch(ids.getValue("Ridge"), """{"name": "Ridge Top", "power": "LOW", "scanList": "Hills"}""").andExpect { status { isOk() } }
            .andReturn().response.contentAsString.let(json::readTree)["channels"][ids.getValue("Ridge")]["power"].asString() shouldBe "low"
        hide(ids.getValue("Valley"), true).andExpect { status { isOk() } }

        val common = preview(alice)
        names(common) shouldContainExactlyInAnyOrder listOf("TG 9990", "Ridge Top")
        common["scanLists"].toList().map { it["name"].asString() } shouldContain "Hills"
        common["channels"].toList().single { it["name"].asString() == "Ridge Top" }["power"].asString() shouldBe "low"
        val entries = common["entries"].toList().filter { it["stage"].asString() == "edit:common" }.map { it["code"].asString() }
        // Ridge left its site's scan list for Hills and Valley is hidden, so the site's list is emptied.
        entries shouldContainExactlyInAnyOrder listOf("EDIT_CHANNEL", "EDIT_HIDDEN", "EDIT_EMPTIED")
        names(preview(alice, radio)) shouldContainExactlyInAnyOrder listOf("TG 9990", "Ridge Top")

        val written = generate(alice, "channels.csv").lines().drop(1).filter { it.isNotBlank() }.map { it.split(',')[1].trim('"') }
        written shouldContainExactlyInAnyOrder listOf("TG 9990", "Ridge Top")
    }

    @Test
    fun `edits survive a re-import, and an edit whose channel is gone is reported, kept and listed as unused`() {
        val ridge = ids.getValue("Ridge")
        patch(ridge, """{"name": "Ridge Top"}""").andExpect { status { isOk() } }
        upload()
        names(preview(alice)) shouldContain "Ridge Top"

        // Ridge hidden in the pool leaves the recipe's selection, and so the codeplug.
        mockMvc.put("/api/pool/repeaters/${ridge.removePrefix("ch-").removeSuffix("-fm")}/hidden") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"hidden": true}"""
        }.andExpect { status { isOk() } }
        val unused = preview(alice)["entries"].toList().filter { it["code"].asString() == "EDIT_UNUSED" }
        unused.map { it["subject"].asString() } shouldContainExactly listOf(ridge)
        val edits = edits(alice)
        edits["unused"].toList().map { it.asString() } shouldContainExactly listOf(ridge)
        edits["channels"][ridge]["name"].asString() shouldBe "Ridge Top"
    }

    @Test
    fun `bad values are refused naming each field, and nothing is saved`() {
        val refused = json.readTree(
            patch(ids.getValue("Ridge"), """{"name": " ", "power": "turbo", "rxHz": "146000000"}""")
                .andExpect { status { isBadRequest() } }.andReturn().response.contentAsString,
        )["errors"]
        refused["name"].asString() shouldBe "is required"
        refused["power"].asString() shouldBe "is one of min, low, mid, high, max"
        refused["rxHz"].asString() shouldBe "is not a channel field an edit can set"
        patch(ids.getValue("Ridge"), """{"name": null}""").andExpect { status { isBadRequest() } }
        hide(ids.getValue("Ridge"), null).andExpect { status { isBadRequest() } }
        edits(alice)["channels"].isEmpty shouldBe true
        mockMvc.get("/api/recipes/$recipe/codeplug/edits") { with(alice); param("layer", "target-qdmr/d168uv") }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `undo removes one field's edit, and reset removes them all`() {
        val ridge = ids.getValue("Ridge")
        patch(ridge, """{"name": "Ridge Top", "power": "low", "scanList": null}""").andExpect { status { isOk() } }
        hide(ids.getValue("Valley"), true).andExpect { status { isOk() } }
        // A cleared field is stored as null and read back as such.
        edits(alice)["channels"][ridge]["scanList"].isNull shouldBe true

        mockMvc.delete("/api/recipes/$recipe/codeplug/edits/channels/$ridge/name") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        val ridgeNow = preview(alice)["channels"].toList().single { it["id"].asString() == ridge }
        (ridgeNow["name"].asString() to ridgeNow["power"].asString()) shouldBe ("Ridge" to "low")

        mockMvc.delete("/api/recipes/$recipe/codeplug/edits") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        names(preview(alice)) shouldContainExactlyInAnyOrder listOf("TG 9990", "Ridge", "Valley")
        edits(alice)["hidden"].toList().shouldBeEmpty()
    }

    @Test
    fun `a viewer sees the edits but cannot change them, and a copy keeps them`() {
        patch(ids.getValue("Ridge"), """{"name": "Ridge Top"}""").andExpect { status { isOk() } }
        mockMvc.put("/api/recipes/$recipe/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        mockMvc.put("/api/sources/$source/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }

        names(preview(bob)) shouldContain "Ridge Top"
        edits(bob)["channels"][ids.getValue("Ridge")]["name"].asString() shouldBe "Ridge Top"
        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/${ids.getValue("Ridge")}") {
            with(bob); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Bob's"}"""
        }.andExpect { status { isNotFound() } }
        mockMvc.delete("/api/recipes/$recipe/codeplug/edits") { with(bob); with(csrf()) }.andExpect { status { isNotFound() } }

        val copy = json.readTree(
            mockMvc.post("/api/recipes/$recipe/copy") { with(bob); with(csrf()) }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["recipe"]["id"].asLong()
        val copied = json.readTree(mockMvc.get("/api/recipes/$copy/codeplug/edits") { with(bob) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)
        copied["channels"][ids.getValue("Ridge")]["name"].asString() shouldBe "Ridge Top"
        names(json.readTree(mockMvc.get("/api/recipes/$copy/codeplug") { with(bob) }.andReturn().response.contentAsString)) shouldContain "Ridge Top"
        names(preview(alice)) shouldNotContain "Bob's"
    }

    @Test
    fun `an edited zone layout shows in the views and the generated zones, in its order`() {
        val (hill, ridge, valley) = listOf("TG 9990", "Ridge", "Valley").map(ids::getValue)
        layout(
            """{"zones": [{"id": "zone-fm", "name": " FM   sites ", "channelIds": ["$valley", "$ridge"]},
                         {"id": "zone-dmr", "name": "DMR", "channelIds": ["$hill"]}]}""",
        ).andExpect { status { isOk() } }

        val common = preview(alice)
        zones(common) shouldContainExactly listOf("FM sites" to listOf("Valley", "Ridge"), "DMR" to listOf("TG 9990"))
        names(common) shouldContainExactly listOf("Valley", "Ridge", "TG 9990")
        zones(preview(alice, radio)) shouldContainExactly listOf("FM sites" to listOf("Valley", "Ridge"), "DMR" to listOf("TG 9990"))
        generate(alice, "zones.csv").lines().drop(1).filter { it.isNotBlank() } shouldContainExactly
            listOf("1,FM sites,Valley|Ridge", "2,DMR,TG 9990")
    }

    @Test
    fun `channels the layout does not place go to New with a warning, gone ones leave silently, and undo restores the transforms' zones`() {
        val transformed = zones(preview(alice))
        val (hill, ridge) = listOf("TG 9990", "Ridge").map(ids::getValue)
        layout("""{"zones": [{"id": "zone-mine", "name": "Mine", "channelIds": ["$hill", "$ridge"]}]}""").andExpect { status { isOk() } }

        val placed = preview(alice)
        zones(placed) shouldContainExactly listOf("Mine" to listOf("TG 9990", "Ridge"), "New" to listOf("Valley"))
        placed["entries"].toList().filter { it["code"].asString() == "EDIT_NEW_CHANNEL" }
            .map { it["severity"].asString() to it["subject"].asString() } shouldContainExactly listOf("WARN" to "Valley")

        // Ridge hidden in the pool leaves the codeplug, and so the layout, without an unused-edit entry.
        mockMvc.put("/api/pool/repeaters/${ridge.removePrefix("ch-").removeSuffix("-fm")}/hidden") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"hidden": true}"""
        }.andExpect { status { isOk() } }
        val shrunk = preview(alice)
        zones(shrunk) shouldContainExactly listOf("Mine" to listOf("TG 9990"), "New" to listOf("Valley"))
        shrunk["entries"].toList().map { it["code"].asString() } shouldNotContain "EDIT_UNUSED"
        edits(alice)["zones"][0]["channelIds"].toList().map { it.asString() } shouldContainExactly listOf(hill, ridge)

        // Undoing the channel edits leaves the layout.
        patch(valley(), """{"name": "Valley Low"}""").andExpect { status { isOk() } }
        mockMvc.delete("/api/recipes/$recipe/codeplug/edits/channels") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        edits(alice)["channels"].isEmpty shouldBe true
        zones(preview(alice)).map { it.first } shouldContainExactly listOf("Mine", "New")

        mockMvc.delete("/api/recipes/$recipe/codeplug/edits/zones") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        zones(preview(alice)).map { it.first } shouldContainExactly transformed.map { it.first }
        edits(alice)["zones"].isNull shouldBe true
    }

    @Test
    fun `a bad layout is refused, and a viewer cannot set one`() {
        val refused = layout("""{"zones": [{"id": "a", "name": "Hills", "channelIds": []}, {"id": "b", "name": "hills", "channelIds": []}]}""")
            .andExpect { status { isBadRequest() } }.andReturn().response.contentAsString
        json.readTree(refused)["errors"]["zones.name"].asString() shouldBe "must differ from zone to zone: Hills"
        layout("""{"zones": [{"id": "a", "name": "  ", "channelIds": []}]}""").andExpect { status { isBadRequest() } }
        edits(alice)["zones"].isNull shouldBe true

        mockMvc.put("/api/recipes/$recipe/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        mockMvc.put("/api/recipes/$recipe/codeplug/edits/zones") {
            with(bob); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"zones": []}"""
        }.andExpect { status { isNotFound() } }
        mockMvc.delete("/api/recipes/$recipe/codeplug/edits/zones") { with(bob); with(csrf()) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `added FM and DMR channels are in the views, their zone and the generated files`() {
        val ridge = ids.getValue("Ridge")
        val ridgeZone = preview(alice)["zones"].toList().first { zone -> zone["channelIds"].toList().any { it.asString() == ridge } }
        val fm = add("""{"kind": "FM", "name": " Calling  2m ", "rxMhz": "146.52", "txTone": "100", "zone": "${ridgeZone["id"].asString()}", "scanList": "Hills"}""")
            .andExpect { status { isCreated() } }.andReturn().response.contentAsString.let(json::readTree)["id"].asString()
        val dmr = add(
            """{"kind": "dmr", "name": "Hill TS2", "rxMhz": "442.1125", "txMhz": "447.1125", "colorCode": "1", "timeslot": "2",
               "network": "brandmeister", "talkgroup": "9990", "power": "low"}""",
        ).andExpect { status { isCreated() } }.andReturn().response.contentAsString.let(json::readTree)["id"].asString()
        (fm to dmr) shouldBe ("hand-1" to "hand-2")

        val common = preview(alice)
        val channels = common["channels"].toList().associateBy { it["id"].asString() }
        channels.getValue(fm).let { c -> listOf("name", "mode", "rxMhz", "txMhz", "txTone", "scanList").map { c[it].asString() } } shouldBe
            listOf("Calling 2m", "FM", "146.520", "146.520", "100.0", "Hills")
        channels.getValue(dmr).let { c -> listOf("mode", "timeslot", "talkgroup", "power").map { c[it].asString() } } shouldBe
            listOf("DMR", "2", "TG 9990", "low")
        zones(common).single { it.first == ridgeZone["name"].asString() }.second.last() shouldBe "Calling 2m"
        common["entries"].toList().filter { it["code"].asString() == "EDIT_ADDED" }.map { it["subject"].asString() } shouldContainExactlyInAnyOrder
            listOf("Calling 2m", "Hill TS2")
        names(preview(alice, radio)) shouldContain "Calling 2m"
        // The network is stored as the pool names it.
        edits(alice)["added"].toList().map { it["fields"]["network"]?.asString() } shouldContainExactly listOf(null, "BrandMeister")

        val written = generate(alice, "channels.csv").lines().drop(1).filter { it.isNotBlank() }.map { it.split(',')[1].trim('"') }
        written shouldContain "Calling 2m"
        written shouldContain "Hill TS2"
        generate(alice, "zones.csv").lines().single { it.contains("Ridge") }.contains("Calling 2m") shouldBe true
    }

    @Test
    fun `bad values and a talkgroup the viewer cannot see are refused, and nothing is saved`() {
        val refused = errors(add("""{"kind": "fm", "name": " ", "rxMhz": "abc", "colorCode": "1", "txTone": "999.9", "rxHz": "1"}"""))
        refused["name"].asString() shouldBe "is required"
        refused["rxMhz"].asString() shouldBe "must be in MHz, such as 448.575"
        refused["colorCode"].asString() shouldBe "is not a field of FM channels"
        refused["rxHz"].asString() shouldBe "is not a field of an added channel"
        refused.has("txTone") shouldBe true
        errors(add("""{"kind": "ssb", "name": "X", "rxMhz": "14.2"}"""))["kind"].asString() shouldBe "is fm or dmr"
        val dmr = """"kind": "dmr", "name": "Hill TS2", "rxMhz": "442.1125", "network": "BrandMeister""""
        errors(add("""{$dmr, "colorCode": "1", "timeslot": "2", "talkgroup": "3100"}"""))["talkgroup"].asString() shouldBe
            "is not a talkgroup of BrandMeister in your pool"
        errors(add("""{$dmr, "talkgroup": "9990", "timeslot": "3", "colorCode": "16"}""")).let { it["timeslot"].asString() to it["colorCode"].asString() } shouldBe
            ("is 1 or 2" to "must be a number from 0 to 15")
        errors(add("""{"kind": "fm", "name": "X", "rxMhz": "146.52", "zone": "zone-nope"}"""))["zone"].asString() shouldBe "is not one of the zones"
        edits(alice)["added"].toList().shouldBeEmpty()

        mockMvc.put("/api/recipes/$recipe/shares/user-bob-$tag") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        mockMvc.post("/api/recipes/$recipe/codeplug/edits/channels") {
            with(bob); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"kind": "fm", "name": "Bob's", "rxMhz": "146.52"}"""
        }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `an added channel's fields change, and removing it removes it everywhere, the layout included`() {
        val hill = ids.getValue("TG 9990")
        layout("""{"zones": [{"id": "zone-mine", "name": "Mine", "channelIds": ["$hill"]}]}""").andExpect { status { isOk() } }
        val added = add("""{"kind": "fm", "name": "Calling", "rxMhz": "146.52", "zone": "zone-mine"}""")
            .andExpect { status { isCreated() } }.andReturn().response.contentAsString.let(json::readTree)["id"].asString()
        val placed = preview(alice)
        zones(placed).first() shouldBe ("Mine" to listOf("TG 9990", "Calling"))
        placed["entries"].toList().filter { it["code"].asString() == "EDIT_NEW_CHANNEL" }.map { it["subject"].asString() } shouldNotContain "Calling"

        patch(added, """{"name": "Calling 2m", "txMhz": "146.55"}""").andExpect { status { isOk() } }
        preview(alice)["channels"].toList().single { it["id"].asString() == added }
            .let { it["name"].asString() to it["txMhz"].asString() } shouldBe ("Calling 2m" to "146.550")
        patch(added, """{"rxMhz": "lots"}""").andExpect { status { isBadRequest() } }
        mockMvc.delete("/api/recipes/$recipe/codeplug/edits/channels/$added/name") { with(alice); with(csrf()) }.andExpect { status { isBadRequest() } }
        hide(added, true).andExpect { status { isOk() } }

        mockMvc.delete("/api/recipes/$recipe/codeplug/edits/added/$added") { with(alice); with(csrf()) }.andExpect { status { isOk() } }
        val gone = edits(alice)
        gone["added"].toList().shouldBeEmpty()
        gone["hidden"].toList().shouldBeEmpty()
        gone["zones"][0]["channelIds"].toList().map { it.asString() } shouldContainExactly listOf(hill)
        names(preview(alice)) shouldNotContain "Calling 2m"
        zones(preview(alice)).first() shouldBe ("Mine" to listOf("TG 9990"))
        mockMvc.delete("/api/recipes/$recipe/codeplug/edits/added/$added") { with(alice); with(csrf()) }.andExpect { status { isNotFound() } }
    }

    private fun add(body: String): ResultActionsDsl =
        mockMvc.post("/api/recipes/$recipe/codeplug/edits/channels") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun errors(result: ResultActionsDsl): JsonNode =
        json.readTree(result.andExpect { status { isBadRequest() } }.andReturn().response.contentAsString)["errors"]

    private fun valley(): String = ids.getValue("Valley")

    private fun layout(body: String): ResultActionsDsl =
        mockMvc.put("/api/recipes/$recipe/codeplug/edits/zones") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    /** Each zone's name with its channels' names. */
    private fun zones(preview: JsonNode): List<Pair<String, List<String>>> {
        val names = preview["channels"].toList().associate { it["id"].asString() to it["name"].asString() }
        return preview["zones"].toList().map { zone -> zone["name"].asString() to zone["channelIds"].toList().map { names.getValue(it.asString()) } }
    }

    private fun login(name: String): OidcLoginRequestPostProcessor =
        TestLogins.operator(name).also { login ->
            mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
        }

    private fun source(): Long {
        val id = json.readTree(
            mockMvc.post("/api/sources") {
                with(alice); with(csrf())
                contentType = MediaType.APPLICATION_JSON
                content = """{"name": "Made up $tag", "pluginId": "source-csv-import"}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        return id.also { upload(it) }
    }

    private fun upload(id: Long = source) {
        mockMvc.multipart("/api/sources/$id/uploads") {
            file(MockMultipartFile("file", "made-up.csv", "text/csv", csv.toByteArray()))
            with(alice); with(csrf())
        }.andExpect { status { isCreated() } }
    }

    private fun recipe(): Long = json.readTree(
        mockMvc.post("/api/recipes") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Edits $tag", "targets": ["$radio"], "sourceIds": [$source]}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
    )["id"].asLong()

    private fun patch(channelId: String, body: String): ResultActionsDsl =
        mockMvc.patch("/api/recipes/$recipe/codeplug/edits/channels/$channelId") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun hide(channelId: String, hidden: Boolean?): ResultActionsDsl =
        mockMvc.put("/api/recipes/$recipe/codeplug/edits/hidden/$channelId") {
            with(alice); with(csrf())
            contentType = MediaType.APPLICATION_JSON
            content = if (hidden == null) "{}" else """{"hidden": $hidden}"""
        }

    private fun edits(login: OidcLoginRequestPostProcessor): JsonNode =
        json.readTree(mockMvc.get("/api/recipes/$recipe/codeplug/edits") { with(login) }.andExpect { status { isOk() } }.andReturn().response.contentAsString)

    private fun preview(login: OidcLoginRequestPostProcessor, view: String = "common"): JsonNode =
        json.readTree(
            mockMvc.get("/api/recipes/$recipe/codeplug") { with(login); param("view", view) }
                .andExpect { status { isOk() } }.andReturn().response.contentAsString,
        )

    private fun names(preview: JsonNode): List<String> = preview["channels"].toList().map { it["name"].asString() }

    /** A fresh generation's file [file]. */
    private fun generate(login: OidcLoginRequestPostProcessor, file: String): String {
        val runId = json.readTree(
            mockMvc.post("/api/recipes/$recipe/generations") { with(login); with(csrf()) }
                .andExpect { status { isAccepted() } }.andReturn().response.contentAsString,
        )[0]["id"].asLong()
        repeat(100) {
            val run = json.readTree(mockMvc.get("/api/generations/$runId") { with(login) }.andReturn().response.contentAsString)
            if (run["status"].asString() !in setOf("QUEUED", "RUNNING")) {
                run["status"].asString() shouldBe "SUCCEEDED"
                val bytes = mockMvc.get("/api/generations/$runId/artifact") { with(login) }.andReturn().response.contentAsByteArray
                return ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                    generateSequence { zip.nextEntry }.first { it.name == file }.let { zip.readAllBytes().toString(Charsets.UTF_8) }
                }
            }
            Thread.sleep(100)
        }
        error("generation $runId did not finish")
    }
}
