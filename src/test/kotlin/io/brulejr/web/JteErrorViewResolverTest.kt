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

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.security.web.csrf.DefaultCsrfToken

class JteErrorViewResolverTest {

    private val resolver = JteErrorViewResolver()

    private fun request(): MockHttpServletRequest =
        MockHttpServletRequest().apply { setAttribute(CsrfToken::class.java.name, DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "token")) }

    private fun signIn(vararg roles: String) {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken.authenticated("n0call", null, roles.map { SimpleGrantedAuthority("ROLE_$it") })
    }

    @AfterEach
    fun signOut() = SecurityContextHolder.clearContext()

    @Test
    fun `an operator's error page is in the console frame`() {
        signIn("OPERATOR")
        val view = resolver.resolveErrorView(request(), HttpStatus.NOT_FOUND, emptyMap())
        view.viewName shouldBe "error"
        view.status shouldBe HttpStatus.NOT_FOUND
        view.model["status"] shouldBe 404
        (view.model["page"] as PageContext?).shouldNotBeNull().username shouldBe "n0call"
    }

    @Test
    fun `anyone else's error page stands alone`() {
        resolver.resolveErrorView(request(), HttpStatus.INTERNAL_SERVER_ERROR, emptyMap()).model["page"].shouldBeNull()
        signIn()
        resolver.resolveErrorView(request(), HttpStatus.FORBIDDEN, emptyMap()).model["page"].shouldBeNull()
    }
}
