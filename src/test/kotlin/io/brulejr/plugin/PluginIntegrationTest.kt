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
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.security.TestLogins
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import tools.jackson.databind.json.JsonMapper

/** Steps 0a and 1b: the application reports the plugins it loaded, now the CSV and CPEditor imports and the qdmr target. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class PluginIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val jsonMapper: JsonMapper,
) {

    @Test
    fun `info lists the loaded plugins`() {
        mockMvc.get("/actuator/info") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$.plugins[*].id") { value(org.hamcrest.Matchers.containsInAnyOrder("source-csv-import", "source-cpeditor-import", "source-brandmeister-talkgroups", "source-radioid-contacts", "source-radioid-repeaters", "source-nedecn", "source-qdmr-import", "source-anytone-import", "source-chirp-import", "target-qdmr", "target-dm32uv-cps", "target-anytone-cps", "target-cpeditor", "transform-zones", "transform-names", "transform-scan-lists", "transform-order")) }
        }
    }

    @Test
    fun `health includes the plugin registry`() {
        mockMvc.get("/actuator/health") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$.components.plugin.status") { value("UP") }
            jsonPath("$.components.plugin.details.counts.SOURCE") { value(8) }
            jsonPath("$.components.plugin.details.counts.CONTACT_SOURCE") { value(1) }
            jsonPath("$.components.plugin.details.counts.TARGET") { value(4) }
            jsonPath("$.components.plugin.details.counts.TRANSFORM") { value(4) }
        }
    }

    @Test
    fun `REST endpoint lists the plugins`() {
        mockMvc.get("/api/plugins") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(17) }
        }
    }

    @Test
    fun `REST endpoint describes one plugin`() {
        mockMvc.get("/api/plugins/source-csv-import") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$.kind") { value("SOURCE") }
            jsonPath("$.parameters[0].type.kind") { value("upload") }
        }
    }

    @Test
    fun `an unknown plugin id gets 404`() {
        mockMvc.get("/api/plugins/target-nothing") { with(TestLogins.operator()) }.andExpect {
            status { isNotFound() }
        }
    }

    @Test
    fun `descriptors serialize with each parameter's kind`() {
        val descriptor = TestPlugin(
            "transform-area",
            PluginKind.TRANSFORM,
            listOf(
                ParameterSpec("centre", "Centre", ParameterType.GeoPoint, required = true),
                ParameterSpec("network", "Network", ParameterType.Choice(listOf(ParameterOption("BM", "BrandMeister")))),
            ),
        ).descriptor
        val json = jsonMapper.writeValueAsString(descriptor)
        json shouldContain "\"kind\":\"geoPoint\""
        json shouldContain "\"kind\":\"choice\""
        json shouldContain "\"options\":[{\"value\":\"BM\",\"label\":\"BrandMeister\"}]"
    }
}
