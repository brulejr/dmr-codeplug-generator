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

package io.brulejr.security

import io.brulejr.TestcontainersConfiguration
import io.brulejr.account.AccountRepository
import io.brulejr.account.LoginIdentity
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpSession
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post

/** Step 0b with the `local-login` profile used in development and docker/local. */
@SpringBootTest(properties = ["LOCAL_OPERATOR_PASSWORD=operator-password", "LOCAL_ADMIN_PASSWORD=admin-password"])
@AutoConfigureMockMvc
@ActiveProfiles("local-login")
@Import(TestcontainersConfiguration::class)
class LocalLoginIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val accountRepository: AccountRepository,
) {

    @Test
    fun `an anonymous page request is redirected to the login form`() {
        mockMvc.get("/profile").andExpect {
            status { is3xxRedirection() }
            redirectedUrl("/login")
        }
    }

    @Test
    fun `the login form is the console's own page`() {
        mockMvc.get("/login").andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("name=\"username\"")) }
            content { string(org.hamcrest.Matchers.containsString("/assets/console.css")) }
        }
        mockMvc.get("/login") { param("error", "") }.andExpect {
            content { string(org.hamcrest.Matchers.containsString("Wrong user name or password")) }
        }
    }

    @Test
    fun `an htmx request without a session is sent to the login page as a whole`() {
        mockMvc.get("/pool/results") { header("HX-Request", "true") }.andExpect {
            status { isUnauthorized() }
            header { string("HX-Redirect", "/login") }
        }
    }

    @Test
    fun `an API tool posting with HTTP Basic needs no CSRF token, a session post does`() {
        mockMvc.post("/api/sources") {
            with(httpBasic("operator", "operator-password"))
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "Bruno", "pluginId": "source-csv-import"}"""
        }.andExpect { status { isCreated() } }

        val session = MockHttpSession()
        mockMvc.post("/login") {
            this.session = session
            with(csrf())
            param("username", "operator")
            param("password", "operator-password")
        }
        mockMvc.post("/api/sources") {
            this.session = session
            contentType = MediaType.APPLICATION_JSON
            content = """{"name": "No token", "pluginId": "source-csv-import"}"""
        }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `an anonymous API request gets 401, not a redirect`() {
        mockMvc.get("/api/plugins").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `a form login creates the account and continues`() {
        mockMvc.post("/login") {
            with(csrf())
            param("username", "admin")
            param("password", "admin-password")
        }.andExpect { status { is3xxRedirection() } }

        val account = accountRepository.findByOidcIssuerAndOidcSubject(LoginIdentity.LOCAL_ISSUER, "admin").shouldNotBeNull()
        account.admin shouldBe true
    }

    @Test
    fun `a wrong password is refused`() {
        mockMvc.post("/login") {
            with(csrf())
            param("username", "operator")
            param("password", "wrong-password")
        }.andExpect { redirectedUrl("/login?error") }
    }

    @Test
    fun `after logging out, the next login goes to the start page, not back to the login`() {
        // The browser flow: log in as one user, log out, follow the redirect, log in as another.
        val session = MockHttpSession()
        mockMvc.post("/login") {
            this.session = session
            with(csrf())
            param("username", "admin")
            param("password", "admin-password")
        }.andExpect { redirectedUrl("/") }

        mockMvc.post("/logout") {
            this.session = session
            with(csrf())
            accept = org.springframework.http.MediaType.TEXT_HTML
        }.andExpect { redirectedUrl("/login?logout") }

        val signedOut = MockHttpSession()
        mockMvc.get("/login?logout") {
            this.session = signedOut
            accept = org.springframework.http.MediaType.TEXT_HTML
        }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("signed out")) }
        }

        mockMvc.post("/login") {
            this.session = signedOut
            with(csrf())
            param("username", "operator")
            param("password", "operator-password")
        }.andExpect { redirectedUrl("/") }
    }

    @Test
    fun `the API accepts HTTP Basic, as Bruno uses`() {
        mockMvc.get("/api/account/me") { with(httpBasic("operator", "operator-password")) }.andExpect {
            status { isOk() }
            jsonPath("$.username") { value("operator") }
            jsonPath("$.admin") { value(false) }
        }
        mockMvc.get("/api/account/me") { with(httpBasic("operator", "nope")) }.andExpect {
            status { isUnauthorized() }
        }
    }
}
