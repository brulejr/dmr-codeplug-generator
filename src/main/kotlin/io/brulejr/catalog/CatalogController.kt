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
import org.springframework.http.HttpStatus
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

/** The pool as JSON: shared rows and the caller's own. */
@RestController
@RequestMapping("/api/pool")
class CatalogController(
    private val catalogService: CatalogService,
    private val accountService: AccountService,
) {

    @GetMapping("/repeaters")
    fun repeaters(
        authentication: Authentication,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) mode: String?,
        @RequestParam(required = false) country: String?,
        @RequestParam(required = false) network: String?,
        @RequestParam(defaultValue = "false") retired: Boolean,
    ): PoolPage<RepeaterSummary> =
        catalogService.repeaters(viewer(authentication), PoolFilter(q, mode, country, network, retired))

    @GetMapping("/repeaters/{id}")
    fun repeater(authentication: Authentication, @PathVariable id: Long): RepeaterDetail =
        catalogService.repeater(viewer(authentication), id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)

    @GetMapping("/simplex")
    fun simplex(
        authentication: Authentication,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) mode: String?,
        @RequestParam(defaultValue = "false") retired: Boolean,
    ): PoolPage<SimplexSummary> =
        catalogService.simplex(viewer(authentication), PoolFilter(q = q, mode = mode, includeRetired = retired))

    private fun viewer(authentication: Authentication): Long =
        requireNotNull(accountService.currentAccount(LoginIdentity.of(authentication)).id)
}
