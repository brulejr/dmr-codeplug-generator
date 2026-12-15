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
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.web.PageContext
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.security.core.Authentication
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam

/**
 * The codeplug editor page (ADR-0045, step 10b): a recipe's codeplug as a grid of its channels,
 * each editable cell saved on change and its row sent back. Viewers of a shared recipe get the
 * page without inputs, and a 404 for every change.
 */
@Controller
class CodeplugEditViewController(
    private val codeplugEditService: CodeplugEditService,
    private val generationService: GenerationService,
    private val accountService: AccountService,
) {

    @GetMapping("/recipes/{id}/codeplug/edit")
    fun page(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam(defaultValue = "") zone: String,
        model: Model,
    ): String {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("recipeId", id)
        model.addAttribute("zone", zone)
        model.addAttribute("budget", generationService.datafill().previewChannelRows)
        try {
            model.addAttribute("editor", codeplugEditService.editor(viewer(authentication), id, CodeplugEdits.COMMON))
            model.addAttribute("error", null)
        } catch (e: GenerationRefusedException) {
            model.addAttribute("editor", null)
            model.addAttribute("error", e.message)
        }
        return "generation/codeplugEditor"
    }

    /** The grid alone, for the zone filter. */
    @GetMapping("/recipes/{id}/codeplug/edit/grid")
    fun grid(authentication: Authentication, @PathVariable id: Long, @RequestParam(defaultValue = "") zone: String, model: Model): String {
        model.addAttribute("editor", codeplugEditService.editor(viewer(authentication), id, CodeplugEdits.COMMON))
        model.addAttribute("zone", zone)
        model.addAttribute("budget", generationService.datafill().previewChannelRows)
        return "generation/codeplugEditorGrid"
    }

    /** Saves the cells sent as `f.<field>`; an empty scan list means none. The row comes back, with any refusal on its cells. */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}")
    fun save(
        authentication: Authentication,
        @PathVariable id: Long,
        @PathVariable channelId: String,
        @RequestParam params: Map<String, String>,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val fields = params.filterKeys { it.startsWith(FIELD) }.map { (key, value) ->
            val field = key.removePrefix(FIELD)
            field to value.takeUnless { field in CHANNEL_CLEARABLE && it.isBlank() }
        }.toMap()
        val errors = try {
            codeplugEditService.setFields(viewer, id, CodeplugEdits.COMMON, channelId, fields)
            emptyMap()
        } catch (e: CodeplugEditException) {
            e.errors
        }
        return row(viewer, id, channelId, model, errors)
    }

    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/undo")
    fun undo(authentication: Authentication, @PathVariable id: Long, @PathVariable channelId: String, @RequestParam field: String, model: Model): String {
        val viewer = viewer(authentication)
        codeplugEditService.undo(viewer, id, CodeplugEdits.COMMON, channelId, field)
        return row(viewer, id, channelId, model)
    }

    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/hidden")
    fun hide(authentication: Authentication, @PathVariable id: Long, @PathVariable channelId: String, @RequestParam hidden: Boolean, model: Model): String {
        val viewer = viewer(authentication)
        codeplugEditService.setHidden(viewer, id, CodeplugEdits.COMMON, channelId, hidden)
        return row(viewer, id, channelId, model)
    }

    /** Deletes the edits of a channel the codeplug no longer has, then reloads the page. */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/forget")
    fun forget(authentication: Authentication, @PathVariable id: Long, @PathVariable channelId: String, response: HttpServletResponse): String {
        codeplugEditService.forget(viewer(authentication), id, CodeplugEdits.COMMON, channelId)
        response.setHeader("HX-Redirect", "/recipes/$id/codeplug/edit")
        return "ui/nothing"
    }

    @PostMapping("/recipes/{id}/codeplug/edit/reset")
    fun reset(authentication: Authentication, @PathVariable id: Long, response: HttpServletResponse): String {
        codeplugEditService.reset(viewer(authentication), id, CodeplugEdits.COMMON)
        response.setHeader("HX-Redirect", "/recipes/$id/codeplug/edit")
        return "ui/nothing"
    }

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(response: HttpServletResponse) = response.sendError(HttpStatus.NOT_FOUND.value())

    /** A bad undo field or channel id: only hand-made requests send one. */
    @ExceptionHandler(CodeplugEditException::class)
    fun refused(response: HttpServletResponse) = response.sendError(HttpStatus.BAD_REQUEST.value())

    private fun row(viewer: Account, id: Long, channelId: String, model: Model, errors: Map<String, String> = emptyMap()): String {
        val editor = codeplugEditService.editor(viewer, id, CodeplugEdits.COMMON)
        val row = editor.rows.firstOrNull { it.channel.id == channelId } ?: throw NoSuchElementException("no channel $channelId")
        model.addAttribute("editor", editor)
        model.addAttribute("row", row.copy(errors = errors))
        return "generation/codeplugEditorRow"
    }

    private fun viewer(authentication: Authentication): Account = accountService.currentAccount(LoginIdentity.of(authentication))

    private companion object {
        const val FIELD = "f."
    }
}
