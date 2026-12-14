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
import io.brulejr.plugin.ParameterForm
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.web.PageContext
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import io.brulejr.plugin.PluginOffException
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
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.server.ResponseStatusException

/**
 * The sources pages: the list with a form for a new source, and each source's upload form and
 * run history. htmx posts get fragments or an `HX-Redirect`; plain posts are redirected.
 */
@Controller
class IngestViewController(
    private val ingestService: IngestService,
    private val accountService: AccountService,
) {

    @GetMapping("/sources")
    fun sources(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        sourcesModel(authentication, csrf, model, SourceForm(), emptyMap())
        return "ingest/sources"
    }

    @PostMapping("/sources")
    fun create(
        authentication: Authentication,
        csrf: CsrfToken,
        @ModelAttribute submitted: SourceForm,
        request: HttpServletRequest,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val form = submitted.copy(params = ParameterForm.read(ingestService.settingSpecs(submitted.pluginId), request.parameterMap))
        val created = ingestService.create(viewer(authentication), form)
        created.source?.let { return redirect(htmx, response, "/sources/${it.id}") }
        sourcesModel(authentication, csrf, model, form, created.errors)
        return if (htmx == null) "ingest/sources" else "ingest/sourceForm"
    }

    /** The new-source form's settings for the kind just chosen. */
    @GetMapping("/sources/parameter-fields")
    fun parameterFields(@RequestParam(required = false) pluginId: String?, model: Model): String {
        model.addAttribute("paramSpecs", ingestService.settingSpecs(pluginId))
        model.addAttribute("paramValues", emptyMap<String, String>())
        model.addAttribute("errors", emptyMap<String, String>())
        model.addAttribute("feed", ingestService.isFeed(pluginId))
        model.addAttribute("schedule", ingestService.defaultSchedule(pluginId))
        model.addAttribute("scheduleZone", ingestService.datafill().scheduleZone.id)
        return "ingest/sourceParams"
    }

    /** The run history alone, which the page polls while a run is going. */
    @GetMapping("/sources/{id}/runs")
    fun runs(authentication: Authentication, @PathVariable id: Long, model: Model): String {
        val viewer = viewer(authentication)
        val source = ingestService.source(viewer, id)
        model.addAttribute("source", source)
        model.addAttribute("runs", ingestService.runs(viewer, id))
        model.addAttribute("feed", ingestService.isFeed(source.pluginId))
        model.addAttribute("error", null)
        return "ingest/runs"
    }

    /** "Run now": starts a feed run and returns the run history, which then follows it. */
    @PostMapping("/sources/{id}/runs")
    fun runNow(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val error = try {
            ingestService.runNow(viewer, id)
            null
        } catch (e: RunInProgressException) {
            e.message
        } catch (e: IllegalArgumentException) {
            e.message
        }
        if (htmx == null && error == null) return redirect(null, response, "/sources/$id")
        sourceModel(authentication, csrf, id, model, error)
        model.addAttribute("announce", htmx != null)
        model.addAttribute("started", error == null)
        return if (htmx == null) "ingest/source" else "ingest/runs"
    }

    @PostMapping("/sources/{id}/schedule")
    fun saveSchedule(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam(required = false) schedule: String?,
        @RequestParam(required = false) enabled: Boolean?,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val form = ScheduleForm(schedule, enabled == true)
        val errors = ingestService.updateSchedule(viewer(authentication), id, form)
        if (htmx == null && errors.isEmpty()) return redirect(null, response, "/sources/$id")
        sourceModel(authentication, csrf, id, model, null)
        if (errors.isNotEmpty()) model.addAttribute("scheduleForm", form)
        model.addAttribute("scheduleErrors", errors)
        model.addAttribute("scheduleSaved", errors.isEmpty())
        return if (htmx == null) "ingest/source" else "ingest/schedule"
    }

    @PostMapping("/sources/{id}/params")
    fun saveSettings(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        request: HttpServletRequest,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val raw = ParameterForm.read(ingestService.settingSpecs(ingestService.source(viewer, id).pluginId), request.parameterMap)
        val errors = ingestService.updateParameters(viewer, id, raw)
        if (htmx == null && errors.isEmpty()) return redirect(null, response, "/sources/$id")
        sourceModel(authentication, csrf, id, model, null, errors)
        if (errors.isNotEmpty()) model.addAttribute("settingValues", raw)
        model.addAttribute("saved", errors.isEmpty())
        return if (htmx == null) "ingest/source" else "ingest/settings"
    }

    /** Shares the viewer's private source; an htmx request gets the Sharing card back. */
    @PostMapping("/sources/{id}/shares")
    fun share(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam username: String,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String = sharing(authentication, csrf, id, htmx, response, model) { viewer -> ingestService.share(viewer, id, username) }

    @PostMapping("/sources/{id}/shares/delete")
    fun unshare(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam username: String,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String = sharing(authentication, csrf, id, htmx, response, model) { viewer -> ingestService.unshare(viewer, id, username) }

    private fun sharing(
        authentication: Authentication,
        csrf: CsrfToken,
        id: Long,
        htmx: String?,
        response: HttpServletResponse,
        model: Model,
        change: (Account) -> List<String>,
    ): String {
        val error = try {
            change(viewer(authentication))
            null
        } catch (e: IllegalArgumentException) {
            e.message
        }
        if (htmx == null && error == null) return redirect(null, response, "/sources/$id")
        sourceModel(authentication, csrf, id, model, null)
        model.addAttribute("shareError", error)
        return if (htmx == null) "ingest/source" else "ingest/sharing"
    }

    @GetMapping("/sources/{id}")
    fun source(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String {
        sourceModel(authentication, csrf, id, model, null)
        return "ingest/source"
    }

    @PostMapping("/sources/{id}/uploads")
    fun upload(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam(required = false) file: MultipartFile?,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val error = try {
            if (file == null || file.isEmpty) "Choose a file to upload." else {
                file.inputStream.use { ingestService.upload(viewer, id, file.originalFilename, file.contentType, file.size, it) }
                null
            }
        } catch (e: IllegalArgumentException) {
            e.message
        } catch (e: RunInProgressException) {
            e.message
        }
        if (htmx == null && error == null) return redirect(null, response, "/sources/$id")
        sourceModel(authentication, csrf, id, model, error)
        // htmx gets the run history back, with the outcome as a toast.
        model.addAttribute("announce", htmx != null)
        return if (htmx == null) "ingest/source" else "ingest/runs"
    }

    @PostMapping("/sources/{id}/delete")
    fun delete(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
    ): String {
        ingestService.delete(viewer(authentication), id)
        return redirect(htmx, response, "/sources")
    }

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(): Nothing = throw ResponseStatusException(HttpStatus.NOT_FOUND)

    /** Deleting a source while it runs: the toast says to wait. */
    @ExceptionHandler(PluginOffException::class)
    fun pluginOff(e: PluginOffException): Nothing = throw ResponseStatusException(HttpStatus.CONFLICT, e.message)

    @ExceptionHandler(RunInProgressException::class)
    fun conflict(e: RunInProgressException): Nothing = throw ResponseStatusException(HttpStatus.CONFLICT, e.message)

    private fun sourcesModel(authentication: Authentication, csrf: CsrfToken, model: Model, form: SourceForm, errors: Map<String, String>) {
        val viewer = viewer(authentication)
        val plugins = ingestService.creatablePlugins(viewer)
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("sources", ingestService.sources(viewer))
        model.addAttribute("plugins", plugins)
        val chosen = if (form.pluginId == null) form.copy(pluginId = plugins.firstOrNull()?.id) else form
        model.addAttribute("form", chosen)
        model.addAttribute("errors", errors)
        model.addAttribute("paramSpecs", ingestService.settingSpecs(chosen.pluginId))
        model.addAttribute("feed", ingestService.isFeed(chosen.pluginId))
        model.addAttribute("schedule", chosen.schedule ?: ingestService.defaultSchedule(chosen.pluginId))
        model.addAttribute("scheduleZone", ingestService.datafill().scheduleZone.id)
    }

    private fun sourceModel(
        authentication: Authentication,
        csrf: CsrfToken,
        id: Long,
        model: Model,
        error: String?,
        settingErrors: Map<String, String> = emptyMap(),
    ) {
        val viewer = viewer(authentication)
        val source = ingestService.source(viewer, id)
        val upload = ingestService.uploadSpec(source.pluginId)
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("source", source)
        model.addAttribute("pluginName", ingestService.pluginName(source))
        model.addAttribute("pluginOn", ingestService.pluginOn(source))
        model.addAttribute("terms", ingestService.pluginTerms(source))
        model.addAttribute("settingSpecs", ingestService.settingSpecs(source.pluginId))
        model.addAttribute("settingValues", source.params)
        model.addAttribute("settingErrors", settingErrors)
        model.addAttribute("uploadLabel", upload?.label ?: "File")
        model.addAttribute("uploadAccept", (upload?.type as? ParameterType.Upload)?.accept?.joinToString(",").orEmpty())
        model.addAttribute("uploadHelp", upload?.help ?: "A file")
        model.addAttribute("canChange", ingestService.canChange(viewer, source))
        val canShare = ingestService.canShare(viewer, source)
        model.addAttribute("canShare", canShare)
        model.addAttribute("shares", if (canShare) ingestService.shares(viewer, id) else emptyList<String>())
        model.addAttribute("sharedBy", ingestService.sharedBy(viewer, source))
        model.addAttribute("runs", ingestService.runs(viewer, id))
        model.addAttribute("maxUploadMb", ingestService.datafill().maxUploadSize.toMegabytes())
        model.addAttribute("error", error)
        model.addAttribute("feed", ingestService.isFeed(source.pluginId))
        model.addAttribute("scheduleForm", ScheduleForm(source.schedule, source.enabled))
        model.addAttribute("scheduleErrors", emptyMap<String, String>())
        model.addAttribute("scheduleZone", ingestService.datafill().scheduleZone.id)
    }

    /** htmx follows `HX-Redirect`; a plain form post gets an ordinary redirect. */
    private fun redirect(htmx: String?, response: HttpServletResponse, to: String): String {
        if (htmx == null) return "redirect:$to"
        response.setHeader("HX-Redirect", to)
        return "ui/nothing"
    }

    private fun viewer(authentication: Authentication): Account = accountService.currentAccount(LoginIdentity.of(authentication))
}
