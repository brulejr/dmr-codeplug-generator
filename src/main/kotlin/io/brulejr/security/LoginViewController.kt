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

import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping

/**
 * The local login page, in the console's style (ADR-0020). Spring Security handles the post;
 * a failed login comes back with `?error`, a logout with `?logout`. With OIDC, Authelia is the
 * login page and this controller is not loaded.
 */
@Controller
@ConditionalOnProperty(prefix = "dmr.account", name = ["login-mode"], havingValue = "local")
class LoginViewController {

    @GetMapping("/login")
    fun login(csrf: CsrfToken, request: HttpServletRequest, model: Model): String {
        // Present without a value (`?logout`), so asked for by name rather than bound.
        model.addAttribute("csrfParameter", csrf.parameterName)
        model.addAttribute("csrfToken", csrf.token)
        model.addAttribute("failed", request.parameterMap.containsKey("error"))
        model.addAttribute("signedOut", request.parameterMap.containsKey("logout"))
        return "security/login"
    }
}
