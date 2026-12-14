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

package io.brulejr

import io.brulejr.security.TestLogins
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class DmrCodeplugGeneratorApplicationTests(@Autowired private val mockMvc: MockMvc) {

    @Test
    fun `health is public but shows only the status`() {
        mockMvc.get("/actuator/health").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("UP") }
            jsonPath("$.components") { doesNotExist() }
        }
    }

    @Test
    fun `operators see the health of every feature`() {
        mockMvc.get("/actuator/health") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$.components.db.status") { value("UP") }
            jsonPath("$.components.account.status") { value("UP") }
            jsonPath("$.components.account.details.loginMode") { value("OIDC") }
            jsonPath("$.components.plugin.status") { value("UP") }
        }
    }

    @Test
    fun `the start page is the dashboard`() {
        mockMvc.get("/") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("Dashboard · DMR Codeplugs")) }
        }
    }

    @Test
    fun `info describes the login`() {
        mockMvc.get("/actuator/info") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$.account.loginMode") { value("OIDC") }
            jsonPath("$.account.operatorGroup") { value("dmr-operators") }
        }
    }

    @Test
    fun `info reports the build's version and commit`() {
        val version = java.io.File("gradle.properties").readLines().first { it.startsWith("version=") }.substringAfter('=').trim()
        mockMvc.get("/actuator/info") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$.build.version") { value(version) }
            jsonPath("$.build.artifact") { value("dmr-codeplug-generator") }
            jsonPath("$.build.commit") { value(org.hamcrest.Matchers.matchesPattern("[0-9a-f]{7,40}|unknown")) }
        }
    }
}
