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

import io.brulejr.web.PageContext
import jakarta.validation.Validator
import org.springframework.security.core.Authentication
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.validation.BindingResult
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader

/** The profile page: the operator's callsign and DMR ID, saved through htmx. */
@Controller
class AccountViewController(
    private val accountService: AccountService,
    private val validator: Validator,
) {

    @GetMapping("/profile")
    fun profile(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        val account = accountService.currentAccount(LoginIdentity.of(authentication))
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("account", account)
        model.addAttribute("form", ProfileForm.of(account))
        model.addAttribute("errors", emptyMap<String, String>())
        model.addAttribute("saved", false)
        return "account/profile"
    }

    /** Saves the profile. htmx gets the form back; a plain form post is redirected to the page. */
    @PostMapping("/profile")
    fun save(
        authentication: Authentication,
        csrf: CsrfToken,
        @ModelAttribute("form") form: ProfileForm,
        binding: BindingResult,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        model: Model,
    ): String {
        val account = accountService.currentAccount(LoginIdentity.of(authentication))
        // Validated here rather than with @Valid: Spring skips Bean Validation when a field
        // fails to convert, which would hide the other fields' errors.
        val conversionErrors = binding.fieldErrors.filter { it.isBindingFailure }.associate { it.field to "must be a whole number" }
        val errors = validator.validate(form).associate { it.propertyPath.toString() to it.message } + conversionErrors
        val saved = if (errors.isEmpty()) accountService.updateProfile(account, form) else account
        if (htmx == null && errors.isEmpty()) return "redirect:/profile"
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("account", saved)
        model.addAttribute("form", if (errors.isEmpty()) ProfileForm.of(saved) else form)
        model.addAttribute("errors", errors)
        model.addAttribute("saved", errors.isEmpty())
        return if (htmx == null) "account/profile" else "account/profileForm"
    }
}
