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
import io.brulejr.security.TestLogins
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

/** Step 0a: the application starts with no plugins and reports that. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class PluginIntegrationTest(@Autowired private val mockMvc: MockMvc) {

    @Test
    fun `info lists the loaded plugins, none yet`() {
        mockMvc.get("/actuator/info") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$.plugins") { isArray() }
            jsonPath("$.plugins.length()") { value(0) }
        }
    }

    @Test
    fun `health includes the plugin registry`() {
        mockMvc.get("/actuator/health") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$.components.plugin.status") { value("UP") }
            jsonPath("$.components.plugin.details.counts.TARGET") { value(0) }
        }
    }

    @Test
    fun `REST endpoint lists the plugins`() {
        mockMvc.get("/api/plugins") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
    }
}
