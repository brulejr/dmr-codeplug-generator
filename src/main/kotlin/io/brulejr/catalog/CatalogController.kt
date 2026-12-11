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
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.net.URI

/** The pool as JSON: shared rows and the caller's own, with the caller's edits (ADR-0022). */
@RestController
@RequestMapping("/api/pool")
class CatalogController(
    private val catalogService: CatalogService,
    private val poolEditService: PoolEditService,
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

    /** Edits fields (ADR-0022): a JSON object of field to value; null clears the field. */
    @PatchMapping("/repeaters/{id}")
    fun editRepeater(authentication: Authentication, @PathVariable id: Long, @RequestBody changes: Map<String, Any?>): RepeaterDetail =
        poolEditService.editRepeater(viewer(authentication), id, changes.mapValues { it.value?.toString() })

    /** Undoes one field's edit; `plan` undoes the talkgroup plan. */
    @DeleteMapping("/repeaters/{id}/edits/{field}")
    fun undoRepeater(authentication: Authentication, @PathVariable id: Long, @PathVariable field: String): RepeaterDetail =
        poolEditService.undoRepeater(viewer(authentication), id, field)

    @PutMapping("/repeaters/{id}/hidden")
    fun hideRepeater(authentication: Authentication, @PathVariable id: Long, @RequestBody body: Map<String, Boolean>): RepeaterDetail =
        poolEditService.hideRepeater(viewer(authentication), id, hidden(body))

    /** Makes the list the caller's own talkgroup plan for the repeater. */
    @PutMapping("/repeaters/{id}/plan")
    fun setPlan(authentication: Authentication, @PathVariable id: Long, @RequestBody plan: List<PlanInput>): RepeaterDetail =
        poolEditService.setPlan(viewer(authentication), id, plan)

    @DeleteMapping("/repeaters/{id}/plan")
    fun undoPlan(authentication: Authentication, @PathVariable id: Long): RepeaterDetail =
        poolEditService.undoRepeater(viewer(authentication), id, "plan")

    /** Adds a repeater by hand: `rxMhz`, `txMhz`, `mode` and any editable field. */
    @PostMapping("/repeaters")
    fun addRepeater(authentication: Authentication, @RequestBody input: Map<String, Any?>): ResponseEntity<RepeaterDetail> {
        val viewer = viewer(authentication)
        val id = poolEditService.addRepeater(viewer, input.mapValues { it.value?.toString() })
        return ResponseEntity.created(URI.create("/api/pool/repeaters/$id")).body(catalogService.repeater(viewer, id))
    }

    /** Deletes a repeater the caller added by hand. */
    @DeleteMapping("/repeaters/{id}")
    fun deleteRepeater(authentication: Authentication, @PathVariable id: Long): ResponseEntity<Void> {
        poolEditService.deleteRepeater(viewer(authentication), id)
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/simplex")
    fun simplex(
        authentication: Authentication,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) mode: String?,
        @RequestParam(defaultValue = "false") retired: Boolean,
    ): PoolPage<SimplexSummary> =
        catalogService.simplex(viewer(authentication), PoolFilter(q = q, mode = mode, includeRetired = retired))

    @GetMapping("/simplex/{id}")
    fun simplexChannel(authentication: Authentication, @PathVariable id: Long): SimplexDetail =
        catalogService.simplexChannel(viewer(authentication), id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)

    @PatchMapping("/simplex/{id}")
    fun editSimplex(authentication: Authentication, @PathVariable id: Long, @RequestBody changes: Map<String, Any?>): SimplexDetail =
        poolEditService.editSimplex(viewer(authentication), id, changes.mapValues { it.value?.toString() })

    @DeleteMapping("/simplex/{id}/edits/{field}")
    fun undoSimplex(authentication: Authentication, @PathVariable id: Long, @PathVariable field: String): SimplexDetail =
        poolEditService.undoSimplex(viewer(authentication), id, field)

    @PutMapping("/simplex/{id}/hidden")
    fun hideSimplex(authentication: Authentication, @PathVariable id: Long, @RequestBody body: Map<String, Boolean>): SimplexDetail =
        poolEditService.hideSimplex(viewer(authentication), id, hidden(body))

    /** Adds a simplex channel by hand: `mhz`, `mode` and any editable field. */
    @PostMapping("/simplex")
    fun addSimplex(authentication: Authentication, @RequestBody input: Map<String, Any?>): ResponseEntity<SimplexDetail> {
        val viewer = viewer(authentication)
        val id = poolEditService.addSimplex(viewer, input.mapValues { it.value?.toString() })
        return ResponseEntity.created(URI.create("/api/pool/simplex/$id")).body(catalogService.simplexChannel(viewer, id))
    }

    @DeleteMapping("/simplex/{id}")
    fun deleteSimplex(authentication: Authentication, @PathVariable id: Long): ResponseEntity<Void> {
        poolEditService.deleteSimplex(viewer(authentication), id)
        return ResponseEntity.noContent().build()
    }

    @ExceptionHandler(PoolEditException::class)
    fun refused(e: PoolEditException): ResponseEntity<Map<String, Any>> = ResponseEntity.badRequest().body(mapOf("errors" to e.errors))

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(): ResponseEntity<Void> = ResponseEntity.notFound().build()

    private fun hidden(body: Map<String, Boolean>): Boolean =
        body["hidden"] ?: throw PoolEditException(mapOf("hidden" to "is required: true or false"))

    private fun viewer(authentication: Authentication): Long =
        requireNotNull(accountService.currentAccount(LoginIdentity.of(authentication)).id)
}
