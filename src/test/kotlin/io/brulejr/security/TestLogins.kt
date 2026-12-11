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

import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin
import java.util.UUID

/** OIDC logins for MockMvc tests, each with its own subject unless one is given. */
object TestLogins {
    const val ISSUER = "https://auth.example.test"

    fun oidcUser(
        vararg roles: String,
        subject: String = UUID.randomUUID().toString(),
    ): OidcLoginRequestPostProcessor =
        oidcLogin()
            .idToken { it.issuer(ISSUER).subject(subject).claim("preferred_username", "user-$subject") }
            .authorities(roles.map { SimpleGrantedAuthority("ROLE_$it") } + SimpleGrantedAuthority("OIDC_USER"))

    fun operator(subject: String = UUID.randomUUID().toString()) = oidcUser("OPERATOR", subject = subject)

    fun admin(subject: String = UUID.randomUUID().toString()) = oidcUser("OPERATOR", "ADMIN", subject = subject)
}
