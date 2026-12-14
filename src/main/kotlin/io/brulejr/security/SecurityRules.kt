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

import io.brulejr.account.AccountService
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.AuthorizeHttpRequestsDsl
import org.springframework.security.config.annotation.web.ExceptionHandlingDsl
import org.springframework.security.web.authentication.HttpStatusEntryPoint
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint
import org.springframework.security.web.savedrequest.HttpSessionRequestCache
import org.springframework.security.web.savedrequest.RequestCache
import org.springframework.security.web.util.matcher.AnyRequestMatcher
import org.springframework.security.web.util.matcher.RequestMatcher

// Rules shared by both login modes.

/**
 * Health, static files and error pages are public; the admin pages and their API need the admin
 * role; everything else needs the operator role.
 */
fun AuthorizeHttpRequestsDsl.applicationRules() {
    authorize("/actuator/health", permitAll)
    authorize("/actuator/health/**", permitAll)
    authorize("/assets/**", permitAll)
    authorize("/webjars/**", permitAll)
    authorize("/error", permitAll)
    authorize("/admin", hasRole(AccountService.ADMIN))
    authorize("/admin/**", hasRole(AccountService.ADMIN))
    authorize("/api/admin/**", hasRole(AccountService.ADMIN))
    authorize(anyRequest, hasRole(AccountService.OPERATOR))
}

/**
 * Without a session, API paths (under `/api/`) answer 401, htmx requests answer 401 with
 * `HX-Redirect` to the login, and everything else redirects to the login. A 403 for a missing
 * or stale CSRF token is marked so the console can say why.
 */
fun ExceptionHandlingDsl.consoleExceptionRules(loginUrl: String) {
    defaultAuthenticationEntryPointFor(HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), API_PATHS)
    defaultAuthenticationEntryPointFor(HtmxLoginEntryPoint(loginUrl), HTMX_REQUESTS)
    defaultAuthenticationEntryPointFor(LoginUrlAuthenticationEntryPoint(loginUrl), AnyRequestMatcher.INSTANCE)
    accessDeniedHandler = CsrfAwareAccessDeniedHandler()
}

/**
 * Remembers the page a signed-out user asked for, to go on to it after the login: plain page
 * loads only. An htmx request asks for a fragment, which is no page to land on.
 */
fun consoleRequestCache(): RequestCache =
    HttpSessionRequestCache().apply {
        setRequestMatcher(
            RequestMatcher {
                it.method == "GET" && !HTMX_REQUESTS.matches(it) && !API_PATHS.matches(it) &&
                    !it.requestURI.removePrefix(it.contextPath).startsWith("/assets/")
            },
        )
    }

private val API_PATHS = RequestMatcher { it.requestURI.removePrefix(it.contextPath).startsWith("/api/") }

private val HTMX_REQUESTS = RequestMatcher { it.getHeader("HX-Request") != null }
