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
import io.brulejr.plugins.target.anytonecps.AnytoneCpsTargetPlugin
import io.brulejr.plugins.target.cpeditor.CpeditorTargetPlugin
import io.brulejr.plugins.target.dm32uvcps.Dm32uvCpsTargetPlugin
import io.brulejr.plugins.target.qdmr.QdmrTargetPlugin
import io.brulejr.plugins.transform.core.ZoneCodes
import io.brulejr.pluginapi.target.ChannelNameScope
import io.brulejr.security.TestLogins
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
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
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Step 17a: the Channels transform's zone suffix in a recipe's views, checked when saved and summed up in its row (ADR-0052). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class ZoneSuffixIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val json: JsonMapper,
    @Autowired private val qdmrTarget: QdmrTargetPlugin,
) {
    private val tag = UUID.randomUUID().toString().take(8)
    private val alice: OidcLoginRequestPostProcessor = TestLogins.operator("alice-$tag").also { login ->
        mockMvc.post("/profile") { with(login); with(csrf()); param("callsign", "N0CALL"); param("dmrId", "1234567") }
    }
    private val qdmr = "target-qdmr/qdmr-generic"
    private val dm32uv = "target-dm32uv-cps/dm32uv"
    private val gd168 = "target-anytone-cps/gd168"
    private val csv = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,ctcss_rx,city,region,country,network,talkgroups\n" +
        "repeater,Hill,N0CALL,442.1125,447.1125,DMR,1,,,Sampleton,VT,US,BrandMeister,TS1:9990\n" +
        "repeater,Ridge,N1CALL,443.1125,448.1125,DMR,1,,,Testville,NH,US,BrandMeister,TS1:9990\n"
    private val pins = "# mine\nNH Testville => TST"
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
                content = """{"name": "Suffix $tag", "targets": ["$qdmr", "$dm32uv", "$gd168"], "sourceIds": [$source]}"""
            }.andExpect { status { isCreated() } }.andReturn().response.contentAsString,
        )["id"].asLong()
        putTransforms(id, chain("unique", pins)).andExpect { status { isOk() } }
        return id
    }

    private fun chain(suffix: String, zoneCodes: String, radios: String? = null): String = json.writeValueAsString(
        listOf(
            mapOf("pluginId" to "transform-zones"),
            mapOf(
                "pluginId" to "transform-names",
                "params" to mapOfNotNull("template" to "Parrot", "suffix" to suffix, "zoneCodes" to zoneCodes, radios?.let { "suffixTargets" to it }),
            ),
        ),
    )

    private fun mapOfNotNull(vararg pairs: Pair<String, String>?): Map<String, String> = pairs.filterNotNull().toMap()

    private fun putTransforms(id: Long, body: String): ResultActionsDsl = mockMvc.put("/api/recipes/$id/transforms") {
        with(alice); with(csrf())
        contentType = MediaType.APPLICATION_JSON
        content = body
    }

    private fun preview(view: String): JsonNode = json.readTree(
        mockMvc.get("/api/recipes/$recipe/codeplug") { with(alice); param("view", view) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
    )

    private fun names(node: JsonNode): List<String> = node["channels"].toList().map { it["name"].asString() }

    @Test
    fun `each target's profiles say where their channel names must be unique`() {
        Dm32uvCpsTargetPlugin.DM32UV.channelNames shouldBe ChannelNameScope.CODEPLUG
        AnytoneCpsTargetPlugin.GD168.channelNames shouldBe ChannelNameScope.CODEPLUG
        CpeditorTargetPlugin.DB25D.channelNames shouldBe ChannelNameScope.ZONE
        qdmrTarget.deviceProfiles.map { it.channelNames }.toSet() shouldBe setOf(ChannelNameScope.ANY)
        CodeplugBuilder.NO_RADIO.channelNames shouldBe ChannelNameScope.ANY
    }

    @Test
    fun `on radios that need unique names, only the DM-32UV CPS view has the codes`() {
        names(preview("common")) shouldContainExactlyInAnyOrder listOf("Parrot", "Parrot")
        names(preview(qdmr)) shouldContainExactlyInAnyOrder listOf("Parrot", "Parrot")
        val vermont = ZoneCodes.candidates("VT Sampleton").first()
        val radio = preview(dm32uv)
        names(radio) shouldContainExactlyInAnyOrder listOf("Parrot $vermont", "Parrot TST")
        radio["entries"].toList().map { "${it["code"].asString()} ${it["subject"].asString()}" }.let {
            it.contains("ZONE_CODE NH Testville") shouldBe true
        }
    }

    @Test
    fun `with radios listed, the DM-32UV CPS gets the codes and the GD-168 CPS does not`() {
        putTransforms(recipe, chain("unique", pins, "target-dm32uv-cps")).andExpect { status { isOk() } }
        names(preview(dm32uv)).forEach { it shouldContain Regex(" [A-Z0-9]{1,5}$") }
        // No zone codes on the GD-168; until 17b its target still tags the repeated name itself (ADR-0043).
        val vermont = ZoneCodes.candidates("VT Sampleton").first()
        names(preview(gd168)).none { it.endsWith(" TST") || it.endsWith(" $vermont") } shouldBe true

        // Without a list, both CPS radios need unique names, so both get them.
        putTransforms(recipe, chain("unique", pins)).andExpect { status { isOk() } }
        names(preview(gd168)) shouldContainExactlyInAnyOrder listOf("Parrot $vermont", "Parrot TST")
    }

    @Test
    fun `a radios field not in target form is refused when saving`() {
        val refused = putTransforms(recipe, chain("unique", pins, "DM-32UV")).andExpect { status { isBadRequest() } }
            .andReturn().response.contentAsString
        json.readTree(refused)["errors"].properties().map { it.key } shouldBe listOf("transforms[1].params.suffixTargets")
    }

    @Test
    fun `the Targets tab shows each target as the radios field takes it`() {
        val tab = mockMvc.get("/recipes/$recipe/targets") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        tab shouldContain ">$dm32uv</code>"
        tab shouldContain ">$gd168</code>"
    }

    @Test
    fun `bad zone codes are refused when saving, naming the line, and nothing is saved`() {
        val refused = putTransforms(recipe, chain("always", "NH Testville => TST\nVT Sampleton TST")).andExpect { status { isBadRequest() } }
            .andReturn().response.contentAsString
        json.readTree(refused)["errors"]["transforms[1].params.zoneCodes"].asString() shouldContain "line 2: has no =>"
        transforms()[1]["params"].let {
            it["suffix"].asString() shouldBe "unique"
            it["zoneCodes"].asString() shouldBe pins
        }
    }

    @Test
    fun `the step's row shows the suffix mode and counts the pinned codes`() {
        val row = mockMvc.get("/recipes/$recipe/transforms") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        row shouldContain "Zone suffix: On radios that need unique channel names"
        row shouldContain "Zone codes: 2 lines"
    }

    private fun transforms(): List<JsonNode> = json.readTree(
        mockMvc.get("/api/recipes/$recipe") { with(alice) }.andExpect { status { isOk() } }.andReturn().response.contentAsString,
    )["spec"]["transforms"].toList()
}
