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
import io.brulejr.plugin.PluginSwitch
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** The admin pages' data as JSON, for admins only (the security rules keep everyone else out). */
@RestController
@RequestMapping("/api/admin")
class AdminController(
    private val adminService: AdminService,
    private val accountService: AccountService,
) {

    @GetMapping("/users")
    fun users(): List<AdminUser> = adminService.users()

    @GetMapping("/schedules")
    fun schedules(authentication: Authentication): List<AdminSchedule> =
        adminService.schedules(accountService.currentAccount(LoginIdentity.of(authentication)))

    @GetMapping("/retention")
    fun retention(): AdminRetention = adminService.retention()

    @GetMapping("/plugins")
    fun plugins(): List<PluginSwitch> = adminService.plugins()

    @PutMapping("/plugins/{id}")
    fun switchPlugin(authentication: Authentication, @PathVariable id: String, @RequestBody request: PluginSwitchRequest): PluginSwitch =
        adminService.switchPlugin(accountService.currentAccount(LoginIdentity.of(authentication)), id, request.enabled)

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(e: NoSuchElementException): ResponseEntity<Any> = ResponseEntity.status(HttpStatus.NOT_FOUND).body(mapOf("error" to e.message))

    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(e: IllegalArgumentException): ResponseEntity<Any> = ResponseEntity.badRequest().body(mapOf("error" to e.message))
}
