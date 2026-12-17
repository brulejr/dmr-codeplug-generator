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
import io.brulejr.web.PageContext
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.Authentication
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

@Controller
class GenerationViewController(
    private val generationService: GenerationService,
    private val accountService: AccountService,
) {

    /**
     * Starts a run per target, or [target]'s alone. One run opens its page; several stay on the
     * recipe page, whose list shows them. When they cannot start, the recipe page shows why.
     */
    @PostMapping("/recipes/{id}/generations")
    fun start(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(required = false) target: String?,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String = try {
        val runs = generationService.start(viewer(authentication), id, target)
        redirect(htmx, response, runs.singleOrNull()?.let { "/generations/${it.id}" } ?: "/recipes/$id")
    } catch (e: GenerationRefusedException) {
        if (htmx == null) {
            "redirect:" + if (e.needsProfile) "/profile" else "/recipes/$id"
        } else {
            model.addAttribute("message", e.message)
            model.addAttribute("needsProfile", e.needsProfile)
            "generation/refused"
        }
    }

    /** A recipe's recent runs, for its page. */
    @GetMapping("/recipes/{id}/generations")
    fun recipeRuns(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("runs", generationService.runsOf(viewer(authentication), id))
        model.addAttribute("targets", generationService.targets())
        model.addAttribute("showRecipe", false)
        model.addAttribute("refreshUrl", "/recipes/$id/generations")
        return "generation/runList"
    }

    /** The recipe's codeplug in [view], for the Codeplug card on its page (ADR-0032, ADR-0044). */
    @GetMapping("/recipes/{id}/codeplug")
    fun codeplug(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = PreviewView.COMMON) view: String,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val views = generationService.previewViews(viewer, id)
        if (views.none { it.value == view }) throw NoSuchElementException("the recipe has no view $view")
        model.addAttribute("recipeId", id)
        model.addAttribute("views", views)
        model.addAttribute("view", views.first { it.value == view })
        model.addAttribute("editable", generationService.ownsRecipe(viewer, id))
        try {
            model.addAttribute("preview", generationService.preview(viewer, id, view))
            model.addAttribute("error", null)
        } catch (e: GenerationRefusedException) {
            model.addAttribute("preview", null)
            model.addAttribute("error", e.message)
        }
        model.addAttribute("budget", generationService.datafill().previewChannelRows)
        return "generation/codeplug"
    }

    @GetMapping("/generations")
    fun runs(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("runs", generationService.runs(viewer(authentication)))
        model.addAttribute("targets", generationService.targets())
        model.addAttribute("retentionDays", generationService.datafill().retention.toDays())
        return "generation/generations"
    }

    /** The Generations list alone, which polls itself while a run is unfinished. */
    @GetMapping("/generations/list")
    fun runList(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("runs", generationService.runs(viewer(authentication)))
        model.addAttribute("targets", generationService.targets())
        model.addAttribute("refreshUrl", "/generations/list")
        return "generation/runList"
    }

    @GetMapping("/generations/{id}")
    fun run(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String {
        panelModel(authentication, id, model)
        model.addAttribute("page", PageContext.of(authentication, csrf))
        return "generation/generation"
    }

    /** What the run wrote (ADR-0046), for its Codeplug card; a note for a run that kept none. */
    @GetMapping("/generations/{id}/codeplug")
    fun runCodeplug(authentication: Authentication, @PathVariable id: Long, model: Model): String {
        val viewer = viewer(authentication)
        val run = generationService.run(viewer, id)
        model.addAttribute("run", run)
        model.addAttribute("preview", runCatching { generationService.runCodeplug(viewer, id) }.getOrNull())
        model.addAttribute("budget", generationService.datafill().previewChannelRows)
        return "generation/runCodeplug"
    }

    @GetMapping("/generations/{id}/panel")
    fun panel(authentication: Authentication, @PathVariable id: Long, model: Model): String {
        panelModel(authentication, id, model)
        return "generation/panel"
    }

    /**
     * Deletes a finished generation (ADR-0028). From a list, htmx removes the row and shows a
     * toast; from the generation's own page ([back] set) it goes back to the list.
     */
    @PostMapping("/generations/{id}/delete")
    fun delete(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(required = false) back: String?,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val error = try {
            generationService.delete(viewer(authentication), id)
            null
        } catch (e: GenerationBusyException) {
            e.message
        }
        if (htmx == null || (back != null && error == null)) return redirect(htmx, response, if (error == null) "/generations" else "/generations/$id")
        // On error, the row stays: htmx is told not to swap it.
        if (error != null) response.setHeader("HX-Reswap", "none")
        model.addAttribute("message", error ?: "Generation deleted")
        model.addAttribute("level", if (error == null) "success" else "warning")
        return "ui/toast"
    }

    @GetMapping("/generations/{id}/events", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun events(authentication: Authentication, @PathVariable id: Long): SseEmitter =
        generationService.events(viewer(authentication), id)

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(response: HttpServletResponse) = response.sendError(HttpStatus.NOT_FOUND.value())

    private fun panelModel(authentication: Authentication, id: Long, model: Model) {
        val run = generationService.run(viewer(authentication), id)
        model.addAttribute("run", run)
        model.addAttribute("targetLabel", generationService.targets()[run.target]?.label ?: run.target)
        model.addAttribute("report", generationService.report(run))
    }

    /** htmx follows `HX-Redirect`; a plain form post gets an ordinary redirect. */
    private fun redirect(htmx: String?, response: HttpServletResponse, to: String): String {
        if (htmx == null) return "redirect:$to"
        response.setHeader("HX-Redirect", to)
        return "ui/nothing"
    }

    private fun viewer(authentication: Authentication): Account = accountService.currentAccount(LoginIdentity.of(authentication))
}
