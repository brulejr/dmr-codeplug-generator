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

package io.brulejr.account

import io.brulejr.TestcontainersConfiguration
import io.brulejr.security.TestLogins
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import java.time.Instant
import java.util.UUID

/**
 * Step 0b: what an OIDC login does with the `groups` claim. The provider's part (token and
 * user info) is replaced by a fake; accounts go to the Testcontainers database.
 */
@SpringBootTest
@Import(TestcontainersConfiguration::class)
class AccountOidcUserServiceTest(
    @Autowired private val accountService: AccountService,
    @Autowired private val accountRepository: AccountRepository,
) {

    private fun login(vararg groups: String, subject: String = UUID.randomUUID().toString()): OidcUser {
        val now = Instant.now()
        val idToken = OidcIdToken(
            "token",
            now,
            now.plusSeconds(300),
            mapOf(
                "iss" to TestLogins.ISSUER,
                "sub" to subject,
                "preferred_username" to "jdoe",
                "email" to "jdoe@example.test",
                "groups" to groups.toList(),
            ),
        )
        val provider = mockk<OAuth2UserService<OidcUserRequest, OidcUser>>()
        every { provider.loadUser(any()) } returns
            DefaultOidcUser(listOf(SimpleGrantedAuthority("OIDC_USER")), idToken)
        return AccountOidcUserService(provider, accountService).loadUser(mockk())
    }

    private fun authorities(user: OidcUser) = user.authorities.map { it.authority }

    @Test
    fun `an operator gets the operator role and an account`() {
        val subject = UUID.randomUUID().toString()
        val user = login("dmr-operators", "other", subject = subject)

        authorities(user) shouldContain "ROLE_OPERATOR"
        authorities(user) shouldNotContain "ROLE_ADMIN"
        val account = accountRepository.findByOidcIssuerAndOidcSubject(TestLogins.ISSUER, subject).shouldNotBeNull()
        account.username shouldBe "jdoe"
        account.email shouldBe "jdoe@example.test"
        account.admin shouldBe false
    }

    @Test
    fun `the admin group adds the admin role`() {
        val subject = UUID.randomUUID().toString()
        val user = login("dmr-operators", "dmr-admins", subject = subject)

        authorities(user) shouldContain "ROLE_OPERATOR"
        authorities(user) shouldContain "ROLE_ADMIN"
        accountRepository.findByOidcIssuerAndOidcSubject(TestLogins.ISSUER, subject).shouldNotBeNull().admin shouldBe true
    }

    @Test
    fun `without the operator group the login is refused and no account is created`() {
        val subject = UUID.randomUUID().toString()
        val error = shouldThrow<OAuth2AuthenticationException> { login("dmr-admins", subject = subject) }

        error.error.errorCode shouldBe AccountOidcUserService.NOT_OPERATOR
        accountRepository.findByOidcIssuerAndOidcSubject(TestLogins.ISSUER, subject).shouldBeNull()
    }

    @Test
    fun `a second login updates the account instead of adding one`() {
        val subject = UUID.randomUUID().toString()
        login("dmr-operators", subject = subject)
        val first = accountRepository.findByOidcIssuerAndOidcSubject(TestLogins.ISSUER, subject).shouldNotBeNull()
        val before = accountRepository.count()

        login("dmr-operators", "dmr-admins", subject = subject)

        accountRepository.count() shouldBe before
        val second = accountRepository.findByOidcIssuerAndOidcSubject(TestLogins.ISSUER, subject).shouldNotBeNull()
        second.id shouldBe first.id
        second.admin shouldBe true
        second.createdAt shouldBe first.createdAt
    }
}
