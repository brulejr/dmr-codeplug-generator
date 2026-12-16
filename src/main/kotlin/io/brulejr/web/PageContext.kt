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

package io.brulejr.web

import io.brulejr.account.AccountService
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.security.web.csrf.CsrfToken

/**
 * What the layout needs on every signed-in page: who is signed in, and the CSRF token for forms
 * and for the header `console.js` adds to htmx requests.
 */
data class PageContext(
    val username: String,
    val email: String?,
    val admin: Boolean,
    /** Signed in with a local user rather than through Authelia: the top bar says so. */
    val localLogin: Boolean,
    val csrfParameter: String,
    val csrfHeader: String,
    val csrfToken: String,
) {
    /** The letter in the user menu's avatar. */
    val initial: String get() = username.take(1).uppercase()

    /** The application's version, shown muted in the sidebar's brand. */
    val version: String? get() = AppVersion.current

    companion object {
        fun of(authentication: Authentication, csrf: CsrfToken): PageContext {
            val principal = authentication.principal as? OidcUser
            return PageContext(
                username = principal?.preferredUsername ?: authentication.name,
                email = principal?.email,
                admin = authentication.authorities.any { it.authority == AccountService.ADMIN_AUTHORITY },
                localLogin = principal == null,
                csrfParameter = csrf.parameterName,
                csrfHeader = csrf.headerName,
                csrfToken = csrf.token,
            )
        }

        /** The page context for an error page, when the request came from someone who may use the console. */
        fun forOperator(authentication: Authentication?, csrf: CsrfToken?): PageContext? =
            if (authentication == null || csrf == null || !authentication.isAuthenticated ||
                authentication.authorities.none { it.authority == AccountService.OPERATOR_AUTHORITY }
            ) null else of(authentication, csrf)
    }
}
