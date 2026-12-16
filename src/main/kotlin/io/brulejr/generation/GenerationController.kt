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

package io.brulejr.generation

import io.brulejr.account.Account
import io.brulejr.account.AccountService
import io.brulejr.account.LoginIdentity
import org.springframework.core.io.FileSystemResource
import org.springframework.core.io.Resource
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/** Generations of a user's recipes: start one, follow it, fetch its report and ZIP. */
@RestController
@RequestMapping("/api")
class GenerationController(
    private val generationService: GenerationService,
    private val accountService: AccountService,
) {

    /**
     * 202 with the queued runs, one per target of the recipe, or only [target]'s (ADR-0028);
     * 409 with the reason when they cannot start.
     */
    @PostMapping("/recipes/{id}/generations")
    fun start(authentication: Authentication, @PathVariable id: Long, @RequestParam(required = false) target: String?): ResponseEntity<List<GenerationRun>> =
        ResponseEntity.status(HttpStatus.ACCEPTED).body(generationService.start(viewer(authentication), id, target))

    /**
     * The recipe's codeplug in [view], every channel listed (ADR-0032, ADR-0044): `raw`, `common` (the
     * default) or one of the recipe's targets as `plugin/profile`; 404 for a view it has not.
     */
    @GetMapping("/recipes/{id}/codeplug")
    fun codeplug(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = PreviewView.COMMON) view: String,
    ): CodeplugPreview = generationService.preview(viewer(authentication), id, view)

    @GetMapping("/generations")
    fun runs(authentication: Authentication): List<GenerationRun> = generationService.runs(viewer(authentication))

    @GetMapping("/generations/{id}")
    fun run(authentication: Authentication, @PathVariable id: Long): GenerationRun = generationService.run(viewer(authentication), id)

    /** The report, while the run's artifact is kept; 404 otherwise. */
    @GetMapping("/generations/{id}/report")
    fun report(authentication: Authentication, @PathVariable id: Long): ResponseEntity<GenerationReport> =
        generationService.report(generationService.run(viewer(authentication), id))?.let { ResponseEntity.ok(it) }
            ?: ResponseEntity.notFound().build()

    /** What the run wrote, in the codeplug preview's shape (ADR-0046); 404 for a run that kept none. */
    @GetMapping("/generations/{id}/codeplug")
    fun runCodeplug(authentication: Authentication, @PathVariable id: Long): CodeplugPreview =
        generationService.runCodeplug(viewer(authentication), id)

    @GetMapping("/generations/{id}/artifact")
    fun artifact(authentication: Authentication, @PathVariable id: Long): ResponseEntity<Resource> {
        val path = generationService.artifact(viewer(authentication), id) ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("application/zip"))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(path.fileName.toString()).build().toString())
            .body(FileSystemResource(path))
    }

    /** Deletes a finished generation and its ZIP; 409 while it runs. */
    @DeleteMapping("/generations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(authentication: Authentication, @PathVariable id: Long) = generationService.delete(viewer(authentication), id)

    @ExceptionHandler(GenerationBusyException::class)
    fun busy(e: GenerationBusyException): ResponseEntity<Any> = ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("error" to e.message))

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(): ResponseEntity<Any> = ResponseEntity.notFound().build()

    @ExceptionHandler(GenerationRefusedException::class)
    fun refused(e: GenerationRefusedException): ResponseEntity<Any> =
        ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("error" to e.message, "needsProfile" to e.needsProfile))

    private fun viewer(authentication: Authentication): Account = accountService.currentAccount(LoginIdentity.of(authentication))
}
