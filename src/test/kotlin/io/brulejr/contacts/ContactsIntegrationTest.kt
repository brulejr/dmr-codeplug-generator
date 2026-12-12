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

package io.brulejr.contacts

import io.brulejr.TestcontainersConfiguration
import io.brulejr.security.TestLogins
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

/** Step 2a: the cache status endpoint, health and info; nothing is downloaded. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class ContactsIntegrationTest {

    @Autowired
    lateinit var mockMvc: MockMvc

    @Test
    fun `the cache status lists RadioID without downloading it`() {
        mockMvc.get("/api/contacts/cache") { with(TestLogins.operator()) }.andExpect {
            status { isOk() }
            jsonPath("$[0].pluginId") { value("source-radioid-contacts") }
            jsonPath("$[0].url") { value("https://radioid.net/static/user.csv") }
            jsonPath("$[0].present") { value(false) }
            jsonPath("$[0].fresh") { value(false) }
        }
    }

    @Test
    fun `the cache status needs a login`() {
        mockMvc.get("/api/contacts/cache").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `health and info describe the contact cache`() {
        mockMvc.get("/actuator/health") { with(TestLogins.operator()) }.andExpect {
            jsonPath("$.components.contacts.status") { value("UP") }
            jsonPath("$.components.contacts.details.caches.source-radioid-contacts.present") { value(false) }
        }
        mockMvc.get("/actuator/info") { with(TestLogins.operator()) }.andExpect {
            jsonPath("$.contacts.userAgent") { value(org.hamcrest.Matchers.startsWith("dmr-codeplug-generator/")) }
            jsonPath("$.contacts.sources[0]") { value("source-radioid-contacts") }
        }
    }
}
