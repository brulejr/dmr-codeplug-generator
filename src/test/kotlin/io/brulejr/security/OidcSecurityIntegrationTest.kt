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
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post

/** Step 0b in OIDC mode, the production login. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class OidcSecurityIntegrationTest(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val accountRepository: AccountRepository,
) {

    @Test
    fun `an anonymous page request is redirected to the Authelia login`() {
        mockMvc.get("/profile").andExpect {
            status { is3xxRedirection() }
            redirectedUrl("/oauth2/authorization/authelia")
        }
    }

    @Test
    fun `an anonymous API request gets 401`() {
        mockMvc.get("/api/plugins").andExpect { status { isUnauthorized() } }
        mockMvc.get("/api/account/me").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `a user without the operator role gets 403`() {
        mockMvc.get("/profile") { with(TestLogins.oidcUser()) }.andExpect { status { isForbidden() } }
        mockMvc.get("/api/plugins") { with(TestLogins.oidcUser()) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `an operator sees the profile, backed by an account`() {
        mockMvc.get("/profile") { with(TestLogins.operator(subject = "profile-viewer")) }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("user-profile-viewer")) }
        }
        accountRepository.findByOidcIssuerAndOidcSubject(TestLogins.ISSUER, "profile-viewer").shouldNotBeNull()
    }

    @Test
    fun `the profile saves through htmx, upper-casing the callsign`() {
        mockMvc.post("/profile") {
            with(TestLogins.operator(subject = "profile-saver"))
            with(csrf())
            header("HX-Request", "true")
            param("callsign", "n0call")
            param("dmrId", "3123456")
        }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("Profile saved")) }
        }
        val account = accountRepository.findByOidcIssuerAndOidcSubject(TestLogins.ISSUER, "profile-saver").shouldNotBeNull()
        account.callsign shouldBe "N0CALL"
        account.dmrId shouldBe 3123456
    }

    @Test
    fun `an invalid profile is shown back with errors and not saved`() {
        mockMvc.post("/profile") {
            with(TestLogins.operator(subject = "profile-invalid"))
            with(csrf())
            header("HX-Request", "true")
            param("callsign", "NODIGIT")
            param("dmrId", "abc")
        }.andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.containsString("Callsign must be")) }
            content { string(org.hamcrest.Matchers.containsString("DMR ID must be a whole number")) }
        }
        accountRepository.findByOidcIssuerAndOidcSubject(TestLogins.ISSUER, "profile-invalid")
            .shouldNotBeNull().callsign shouldBe null
    }

    @Test
    fun `a plain form post without htmx is redirected back to the profile`() {
        mockMvc.post("/profile") {
            with(TestLogins.operator())
            with(csrf())
            param("callsign", "N0CALL")
            param("dmrId", "")
        }.andExpect {
            status { is3xxRedirection() }
            redirectedUrl("/profile")
        }
    }

    @Test
    fun `a form post without a CSRF token is refused`() {
        mockMvc.post("/profile") {
            with(TestLogins.operator())
            param("callsign", "N0CALL")
        }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `the API returns the caller's own account`() {
        mockMvc.get("/api/account/me") { with(TestLogins.admin(subject = "api-admin")) }.andExpect {
            status { isOk() }
            jsonPath("$.username") { value("user-api-admin") }
            jsonPath("$.admin") { value(true) }
        }
    }
}
