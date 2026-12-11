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
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.security.core.Authentication
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.server.ResponseStatusException

/**
 * The pool browser and its editing (ADR-0022). Result tables refresh through htmx as the filters
 * change; edit forms post back and get their card again, with a toast or the errors. Hiding,
 * adding and deleting reload the page (`HX-Redirect`, or an ordinary redirect without htmx).
 */
@Controller
class CatalogViewController(
    private val catalogService: CatalogService,
    private val poolEditService: PoolEditService,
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

    // --- repeaters -----------------------------------------------------------------------

    @GetMapping("/pool/repeaters/{id}")
    fun repeater(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String {
        val repeater = catalogService.repeater(viewer(authentication), id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("repeater", repeater)
        model.addAttribute("rows", repeaterEditRows(repeater))
        model.addAttribute("planValues", planDefaults(repeater))
        model.addAttribute("planErrors", emptyMap<String, String>())
        return "catalog/repeater"
    }

    /** Saves the fields the user changed: `f.<field>` beside the value the form showed, `shown.<field>`. */
    @PostMapping("/pool/repeaters/{id}/edit")
    fun editRepeater(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, request: HttpServletRequest, model: Model): String {
        val viewer = viewer(authentication)
        val submitted = formValues(request.parameterMap, "f")
        val shown = formValues(request.parameterMap, "shown")
        model.addAttribute("page", PageContext.of(authentication, csrf))
        try {
            val changes = changedFields(submitted, shown)
            val repeater = poolEditService.editRepeater(viewer, id, changes)
            model.addAttribute("repeater", repeater)
            model.addAttribute("rows", repeaterEditRows(repeater))
            model.addAttribute("message", if (changes.isEmpty()) "Nothing changed" else "Saved")
        } catch (e: PoolEditException) {
            val repeater = catalogService.repeater(viewer, id)!!
            model.addAttribute("repeater", repeater)
            model.addAttribute("rows", repeaterEditRows(repeater, submitted, shown, e.errors))
            model.addAttribute("message", null)
        }
        return "catalog/repeaterEdit"
    }

    @PostMapping("/pool/repeaters/{id}/undo")
    fun undoRepeater(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, @RequestParam field: String, model: Model): String {
        val repeater = poolEditService.undoRepeater(viewer(authentication), id, field)
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("repeater", repeater)
        model.addAttribute("rows", repeaterEditRows(repeater))
        model.addAttribute("message", "${FIELD_LABELS[field] ?: field} back to the sources' value")
        return "catalog/repeaterEdit"
    }

    /** Starts the user's own plan from the plan in use. */
    @PostMapping("/pool/repeaters/{id}/plan/edit")
    fun startPlan(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String {
        val viewer = viewer(authentication)
        val current = catalogService.repeater(viewer, id) ?: throw NoSuchElementException()
        return plan(authentication, csrf, model, poolEditService.setPlan(viewer, id, current.plan.map(PlanInput::of)), "You can now change the plan")
    }

    @PostMapping("/pool/repeaters/{id}/plan/add")
    fun addToPlan(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        request: HttpServletRequest,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val values = formValues(request.parameterMap, "plan")
        val entry = PlanInput(
            timeslot = values["timeslot"]?.toIntOrNull() ?: 0,
            network = values["network"].orEmpty().trim(),
            number = values["number"]?.trim()?.toIntOrNull() ?: 0,
            name = values["name"]?.trim()?.ifEmpty { null },
        )
        return try {
            val repeater = poolEditService.addToPlan(viewer, id, entry)
            plan(authentication, csrf, model, repeater, "Added ${entry.name ?: "TG ${entry.number}"} on TS${entry.timeslot}")
        } catch (e: PoolEditException) {
            plan(authentication, csrf, model, catalogService.repeater(viewer, id)!!, null, values, e.errors.mapKeys { it.key.removePrefix("plan.") })
        }
    }

    @PostMapping("/pool/repeaters/{id}/plan/remove")
    fun removeFromPlan(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam timeslot: Int,
        @RequestParam talkgroupId: Long,
        model: Model,
    ): String = plan(authentication, csrf, model, poolEditService.removeFromPlan(viewer(authentication), id, timeslot, talkgroupId), "Removed from the plan")

    @PostMapping("/pool/repeaters/{id}/plan/undo")
    fun undoPlan(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String =
        plan(authentication, csrf, model, poolEditService.undoRepeater(viewer(authentication), id, "plan"), "Back to the sources' plan")

    @PostMapping("/pool/repeaters/{id}/hide")
    fun hideRepeater(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam hidden: Boolean,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
    ): String {
        poolEditService.hideRepeater(viewer(authentication), id, hidden)
        return redirect(htmx, response, "/pool/repeaters/$id")
    }

    @PostMapping("/pool/repeaters/{id}/delete")
    fun deleteRepeater(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
    ): String {
        poolEditService.deleteRepeater(viewer(authentication), id)
        return redirect(htmx, response, "/pool")
    }

    @GetMapping("/pool/repeaters/new")
    fun newRepeater(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        val values = mapOf("mode" to "DMR", "network" to DEFAULT_NETWORK, "status" to "ON_AIR")
        model.addAttribute("values", values)
        model.addAttribute("errors", emptyMap<String, String>())
        model.addAttribute("rows", newRecordRows(REPEATER_EDITABLE, values, emptyMap()))
        return "catalog/repeaterNew"
    }

    @PostMapping("/pool/repeaters")
    fun addRepeater(
        authentication: Authentication,
        csrf: CsrfToken,
        request: HttpServletRequest,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val values = formValues(request.parameterMap, "f")
        return try {
            val id = poolEditService.addRepeater(viewer(authentication), values)
            redirect(htmx, response, "/pool/repeaters/$id")
        } catch (e: PoolEditException) {
            model.addAttribute("page", PageContext.of(authentication, csrf))
            model.addAttribute("values", values)
            model.addAttribute("errors", e.errors)
            model.addAttribute("rows", newRecordRows(REPEATER_EDITABLE, values, e.errors))
            "catalog/repeaterNew"
        }
    }

    // --- simplex channels ----------------------------------------------------------------

    @GetMapping("/pool/simplex/{id}")
    fun simplex(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String {
        val channel = catalogService.simplexChannel(viewer(authentication), id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("channel", channel)
        model.addAttribute("rows", simplexEditRows(channel))
        return "catalog/simplex"
    }

    @PostMapping("/pool/simplex/{id}/edit")
    fun editSimplex(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, request: HttpServletRequest, model: Model): String {
        val viewer = viewer(authentication)
        val submitted = formValues(request.parameterMap, "f")
        val shown = formValues(request.parameterMap, "shown")
        model.addAttribute("page", PageContext.of(authentication, csrf))
        try {
            val changes = changedFields(submitted, shown)
            val channel = poolEditService.editSimplex(viewer, id, changes)
            model.addAttribute("channel", channel)
            model.addAttribute("rows", simplexEditRows(channel))
            model.addAttribute("message", if (changes.isEmpty()) "Nothing changed" else "Saved")
        } catch (e: PoolEditException) {
            val channel = catalogService.simplexChannel(viewer, id)!!
            model.addAttribute("channel", channel)
            model.addAttribute("rows", simplexEditRows(channel, submitted, shown, e.errors))
            model.addAttribute("message", null)
        }
        return "catalog/simplexEdit"
    }

    @PostMapping("/pool/simplex/{id}/undo")
    fun undoSimplex(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, @RequestParam field: String, model: Model): String {
        val channel = poolEditService.undoSimplex(viewer(authentication), id, field)
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("channel", channel)
        model.addAttribute("rows", simplexEditRows(channel))
        model.addAttribute("message", "${FIELD_LABELS[field] ?: field} back to the sources' value")
        return "catalog/simplexEdit"
    }

    @PostMapping("/pool/simplex/{id}/hide")
    fun hideSimplex(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam hidden: Boolean,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
    ): String {
        poolEditService.hideSimplex(viewer(authentication), id, hidden)
        return redirect(htmx, response, "/pool/simplex/$id")
    }

    @PostMapping("/pool/simplex/{id}/delete")
    fun deleteSimplex(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
    ): String {
        poolEditService.deleteSimplex(viewer(authentication), id)
        return redirect(htmx, response, "/pool")
    }

    @GetMapping("/pool/simplex/new")
    fun newSimplex(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        val values = mapOf("mode" to "FM")
        model.addAttribute("values", values)
        model.addAttribute("errors", emptyMap<String, String>())
        model.addAttribute("rows", newRecordRows(SIMPLEX_EDITABLE, values, emptyMap()))
        return "catalog/simplexNew"
    }

    @PostMapping("/pool/simplex")
    fun addSimplex(
        authentication: Authentication,
        csrf: CsrfToken,
        request: HttpServletRequest,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val values = formValues(request.parameterMap, "f")
        return try {
            val id = poolEditService.addSimplex(viewer(authentication), values)
            redirect(htmx, response, "/pool/simplex/$id")
        } catch (e: PoolEditException) {
            model.addAttribute("page", PageContext.of(authentication, csrf))
            model.addAttribute("values", values)
            model.addAttribute("errors", e.errors)
            model.addAttribute("rows", newRecordRows(SIMPLEX_EDITABLE, values, e.errors))
            "catalog/simplexNew"
        }
    }

    // --- shared --------------------------------------------------------------------------

    /** A row the user may not see, or that went away meanwhile. */
    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(response: HttpServletResponse) {
        response.sendError(HttpStatus.NOT_FOUND.value())
    }

    /** A refused change outside a form, such as deleting a row a source brought: the error page says why. */
    @ExceptionHandler(PoolEditException::class)
    fun refused(e: PoolEditException, response: HttpServletResponse) {
        response.sendError(HttpStatus.CONFLICT.value(), e.errors.values.joinToString("; "))
    }

    private fun plan(
        authentication: Authentication,
        csrf: CsrfToken,
        model: Model,
        repeater: RepeaterDetail,
        message: String?,
        values: Map<String, String> = planDefaults(repeater),
        errors: Map<String, String> = emptyMap(),
    ): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("repeater", repeater)
        model.addAttribute("planValues", values)
        model.addAttribute("planErrors", errors)
        model.addAttribute("message", message)
        return "catalog/repeaterPlan"
    }

    /** The add-talkgroup form's starting values: timeslot 2 and the repeater's network. */
    private fun planDefaults(repeater: RepeaterDetail): Map<String, String> =
        mapOf("timeslot" to "2", "network" to (repeater.fields.network ?: repeater.plan.firstOrNull()?.network ?: DEFAULT_NETWORK))

    private fun addResults(authentication: Authentication, filter: PoolFilter, model: Model) {
        val viewer = viewer(authentication)
        val normalized = filter.normalized()
        model.addAttribute("filter", normalized)
        model.addAttribute("repeaters", catalogService.repeaters(viewer, normalized))
        model.addAttribute("simplex", catalogService.simplex(viewer, normalized))
    }

    /** htmx follows `HX-Redirect`; a plain form post gets an ordinary redirect. */
    private fun redirect(htmx: String?, response: HttpServletResponse, to: String): String {
        if (htmx == null) return "redirect:$to"
        response.setHeader("HX-Redirect", to)
        return "ui/nothing"
    }

    private fun viewer(authentication: Authentication): Long =
        requireNotNull(accountService.currentAccount(LoginIdentity.of(authentication)).id)

    private companion object {
        const val DEFAULT_NETWORK = "BrandMeister"
    }
}
