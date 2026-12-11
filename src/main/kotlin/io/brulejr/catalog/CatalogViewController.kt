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

package io.brulejr.catalog

import io.brulejr.account.AccountService
import io.brulejr.account.LoginIdentity
import io.brulejr.web.PageContext
import org.springframework.http.HttpStatus
import org.springframework.security.core.Authentication
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.server.ResponseStatusException

/** The read-only pool browser; the result tables refresh through htmx as the filters change. */
@Controller
class CatalogViewController(
    private val catalogService: CatalogService,
    private val accountService: AccountService,
) {

    @GetMapping("/pool")
    fun pool(authentication: Authentication, csrf: CsrfToken, @ModelAttribute filter: PoolFilter, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        addResults(authentication, filter, model)
        return "catalog/pool"
    }

    @GetMapping("/pool/results")
    fun results(authentication: Authentication, @ModelAttribute filter: PoolFilter, model: Model): String {
        addResults(authentication, filter, model)
        return "catalog/poolResults"
    }

    @GetMapping("/pool/repeaters/{id}")
    fun repeater(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String {
        val repeater = catalogService.repeater(viewer(authentication), id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("repeater", repeater)
        return "catalog/repeater"
    }

    private fun addResults(authentication: Authentication, filter: PoolFilter, model: Model) {
        val viewer = viewer(authentication)
        val normalized = filter.normalized()
        model.addAttribute("filter", normalized)
        model.addAttribute("repeaters", catalogService.repeaters(viewer, normalized))
        model.addAttribute("simplex", catalogService.simplex(viewer, normalized))
    }

    private fun viewer(authentication: Authentication): Long =
        requireNotNull(accountService.currentAccount(LoginIdentity.of(authentication)).id)
}
