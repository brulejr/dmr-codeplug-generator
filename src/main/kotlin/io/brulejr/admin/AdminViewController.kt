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
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping

/** The admin pages: Users, Schedules and Retention, for admins only. */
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

    @GetMapping("/retention")
    fun retention(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("retention", adminService.retention())
        return "admin/retention"
    }
}
