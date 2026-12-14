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

package io.brulejr.admin

import io.brulejr.account.AccountService
import io.brulejr.account.LoginIdentity
import io.brulejr.web.PageContext
import org.springframework.security.core.Authentication
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.server.ResponseStatusException

/** The admin pages: Users, Schedules, Retention and Plugins, for admins only. */
@Controller
@RequestMapping("/admin")
class AdminViewController(
    private val adminService: AdminService,
    private val accountService: AccountService,
) {

    @GetMapping("", "/")
    fun index(): String = "redirect:/admin/users"

    @GetMapping("/users")
    fun users(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("users", adminService.users())
        return "admin/users"
    }

    @GetMapping("/schedules")
    fun schedules(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("schedules", adminService.schedules(accountService.currentAccount(LoginIdentity.of(authentication))))
        return "admin/schedules"
    }

    @GetMapping("/plugins")
    fun plugins(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("plugins", adminService.plugins())
        return "admin/plugins"
    }

    /** Switches a plugin; an htmx request gets the list back, a plain form post a redirect to it. */
    @PostMapping("/plugins/{id}")
    fun switchPlugin(
        authentication: Authentication,
        csrf: CsrfToken,
        model: Model,
        @PathVariable id: String,
        @RequestParam enabled: Boolean,
        @RequestHeader("HX-Request", required = false) htmx: String?,
    ): String {
        adminService.switchPlugin(accountService.currentAccount(LoginIdentity.of(authentication)), id, enabled)
        if (htmx == null) return "redirect:/admin/plugins"
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("plugins", adminService.plugins())
        return "admin/pluginList"
    }

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(): Nothing = throw ResponseStatusException(HttpStatus.NOT_FOUND)

    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(e: IllegalArgumentException): Nothing = throw ResponseStatusException(HttpStatus.BAD_REQUEST, e.message)

    @GetMapping("/retention")
    fun retention(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("retention", adminService.retention())
        return "admin/retention"
    }
}
