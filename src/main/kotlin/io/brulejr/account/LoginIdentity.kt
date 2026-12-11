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

import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.core.oidc.user.OidcUser

/** Who logged in, independent of how: the parts of a login an account is built from. */
data class LoginIdentity(
    val issuer: String,
    val subject: String,
    val username: String,
    val email: String?,
    val admin: Boolean,
) {
    companion object {
        /** The issuer recorded for form-login users. */
        const val LOCAL_ISSUER = "local"

        fun of(user: OidcUser): LoginIdentity {
            val subject = requireNotNull(user.subject) { "an OIDC user always has a subject" }
            return of(user, subject)
        }

        private fun of(user: OidcUser, subject: String) = LoginIdentity(
            issuer = user.issuer?.toString() ?: user.idToken.getClaimAsString("iss") ?: "unknown",
            subject = subject,
            username = user.preferredUsername ?: subject,
            email = user.email,
            admin = user.authorities.any { it.authority == AccountService.ADMIN_AUTHORITY },
        )

        fun of(authentication: Authentication): LoginIdentity {
            val principal = authentication.principal
            if (principal is OidcUser) return of(principal)
            return LoginIdentity(
                issuer = LOCAL_ISSUER,
                subject = requireNotNull(authentication.name),
                username = requireNotNull(authentication.name),
                email = null,
                admin = authentication.authorities.any { it.authority == AccountService.ADMIN_AUTHORITY },
            )
        }
    }
}
