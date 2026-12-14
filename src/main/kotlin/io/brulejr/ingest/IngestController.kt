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

package io.brulejr.ingest

import io.brulejr.account.Account
import io.brulejr.account.AccountService
import io.brulejr.account.LoginIdentity
import io.brulejr.plugin.PluginOffException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/** Sources and their runs as JSON; uploads are multipart posts with a `file` part. */
@RestController
@RequestMapping("/api/sources")
class IngestController(
    private val ingestService: IngestService,
    private val accountService: AccountService,
) {

    @GetMapping
    fun sources(authentication: Authentication): List<SourceListing> = ingestService.sources(viewer(authentication))

    @PostMapping
    fun create(authentication: Authentication, @RequestBody form: SourceForm): ResponseEntity<Any> {
        val created = ingestService.create(viewer(authentication), form)
        return if (created.source != null) ResponseEntity.status(HttpStatus.CREATED).body(created.source)
        else ResponseEntity.badRequest().body(mapOf("errors" to created.errors))
    }

    @GetMapping("/{id}")
    fun source(authentication: Authentication, @PathVariable id: Long): Source = ingestService.source(viewer(authentication), id)

    /** Replaces a source's settings; 400 with the errors by `params.<key>` when a value is wrong. */
    @PutMapping("/{id}/params")
    fun updateParams(authentication: Authentication, @PathVariable id: Long, @RequestBody params: Map<String, String>): ResponseEntity<Any> {
        val viewer = viewer(authentication)
        val errors = ingestService.updateParameters(viewer, id, params)
        return if (errors.isEmpty()) ResponseEntity.ok(ingestService.source(viewer, id))
        else ResponseEntity.badRequest().body(mapOf("errors" to errors))
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(authentication: Authentication, @PathVariable id: Long) = ingestService.delete(viewer(authentication), id)

    @GetMapping("/{id}/runs")
    fun runs(authentication: Authentication, @PathVariable id: Long): List<SourceRun> = ingestService.runs(viewer(authentication), id)

    /** Starts a feed run ("Run now"): 202 with the run, still running; 409 while one is going. */
    @PostMapping("/{id}/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun runNow(authentication: Authentication, @PathVariable id: Long): SourceRun = ingestService.runNow(viewer(authentication), id)

    /** Replaces a feed's schedule; 400 with the errors when the schedule is wrong. */
    @PutMapping("/{id}/schedule")
    fun updateSchedule(authentication: Authentication, @PathVariable id: Long, @RequestBody form: ScheduleForm): ResponseEntity<Any> {
        val viewer = viewer(authentication)
        val errors = ingestService.updateSchedule(viewer, id, form)
        return if (errors.isEmpty()) ResponseEntity.ok(ingestService.source(viewer, id))
        else ResponseEntity.badRequest().body(mapOf("errors" to errors))
    }

    /** Runs an import; the run in the response says whether it succeeded. */
    @PostMapping("/{id}/uploads")
    @ResponseStatus(HttpStatus.CREATED)
    fun upload(authentication: Authentication, @PathVariable id: Long, @RequestParam file: MultipartFile): SourceRun =
        file.inputStream.use { ingestService.upload(viewer(authentication), id, file.originalFilename, file.contentType, file.size, it) }

    /** The usernames the viewer's private source is shared with (ADR-0038). */
    @GetMapping("/{id}/shares")
    fun shares(authentication: Authentication, @PathVariable id: Long): List<String> = ingestService.shares(viewer(authentication), id)

    /** Shares the viewer's private source with a user; 400 when there is no one by that name. */
    @PutMapping("/{id}/shares/{username}")
    fun share(authentication: Authentication, @PathVariable id: Long, @PathVariable username: String): List<String> =
        ingestService.share(viewer(authentication), id, username)

    @DeleteMapping("/{id}/shares/{username}")
    fun unshare(authentication: Authentication, @PathVariable id: Long, @PathVariable username: String): List<String> =
        ingestService.unshare(viewer(authentication), id, username)

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(): ResponseEntity<Any> = ResponseEntity.notFound().build()

    @ExceptionHandler(AccessDeniedException::class)
    fun forbidden(e: AccessDeniedException): ResponseEntity<Any> = ResponseEntity.status(HttpStatus.FORBIDDEN).body(mapOf("error" to e.message))

    @ExceptionHandler(PluginOffException::class)
    fun pluginOff(e: PluginOffException): ResponseEntity<Any> = ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("error" to e.message))

    @ExceptionHandler(RunInProgressException::class)
    fun conflict(e: RunInProgressException): ResponseEntity<Any> = ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("error" to e.message))

    @ExceptionHandler(IllegalArgumentException::class)
    fun badRequest(e: IllegalArgumentException): ResponseEntity<Any> = ResponseEntity.badRequest().body(mapOf("error" to e.message))

    private fun viewer(authentication: Authentication): Account = accountService.currentAccount(LoginIdentity.of(authentication))
}
