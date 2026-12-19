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
import io.brulejr.recipe.RecipeService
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
import java.net.URLEncoder

/**
 * The codeplug editor page (ADR-0045): a recipe's codeplug as its zones and a grid of its channels.
 * The page sends the grid's first page; the next pages load as it scrolls, and the Zones body when
 * its section first opens. Each editable cell saves on change and its row comes back; a zone change
 * sends back the Zones body, with the grid's first page and the section headers out of band. Every
 * request carries the grid's filters ([EditorFilter], ADR-0051). Viewers of a shared recipe get the page without
 * inputs, and a 404 for every change.
 */
@Controller
class CodeplugEditViewController(
    private val codeplugEditService: CodeplugEditService,
    private val generationService: GenerationService,
    private val accountService: AccountService,
    private val recipeService: RecipeService,
) {

    /** The editor's old address: the Edits tab now (ADR-0048, amendment for 13f and 13g), with the same layer and filters. */
    @GetMapping("/recipes/{id}/codeplug/edit")
    fun moved(
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestParam filters: Map<String, String>,
    ): String = "redirect:" + path(id, layer, EditorFilter.of(filters))

    /**
     * The recipe's Edits tab (ADR-0048, amendment for 13f and 13g): the editor in the recipe's frame, after Targets. A
     * viewer it is shared with sees it read-only, in the shared recipe's frame (ADR-0045).
     */
    @GetMapping("/recipes/{id}/edits")
    fun page(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestParam filters: Map<String, String>,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val recipe = recipeService.readable(viewer, id)
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("recipe", recipe)
        model.addAttribute("headerTargets", recipeService.targetPreviews(recipe))
        model.addAttribute("shared", if (recipe.ownerId == viewer.id) null else recipeService.shared(viewer, id))
        model.addAttribute("filter", EditorFilter.of(filters))
        model.addAttribute("pageRows", pageRows())
        try {
            val editor = codeplugEditService.editor(viewer, id, layer)
            model.addAttribute("editor", editor)
            model.addAttribute("filter", editor.filter(EditorFilter.of(filters)))
            model.addAttribute("error", null)
        } catch (e: GenerationRefusedException) {
            model.addAttribute("editor", null)
            model.addAttribute("error", e.message)
        }
        return "generation/codeplugEditor"
    }

    /** The grid with its first page, for a change of its filters, whose answer pushes the Edits tab's address with them (ADR-0051). */
    @GetMapping("/recipes/{id}/codeplug/edit/grid")
    fun grid(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestParam filters: Map<String, String>,
        model: Model,
        response: HttpServletResponse,
    ): String {
        val editor = codeplugEditService.editor(viewer(authentication), id, layer)
        val filter = editor.filter(EditorFilter.of(filters))
        model.addAttribute("editor", editor)
        model.addAttribute("filter", filter)
        response.setHeader("HX-Push-Url", path(id, layer, filter))
        model.addAttribute("pageRows", pageRows())
        return "generation/codeplugEditorGrid"
    }

    /** The grid's rows from [offset], one page, for its scrolling. */
    @GetMapping("/recipes/{id}/codeplug/edit/rows")
    fun rows(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam(defaultValue = "0") offset: Int,
        model: Model,
    ): String {
        val editor = codeplugEditService.editor(viewer(authentication), id, layer)
        model.addAttribute("editor", editor)
        model.addAttribute("filter", editor.filter(EditorFilter.of(filters)))
        model.addAttribute("offset", offset.coerceAtLeast(0))
        model.addAttribute("pageRows", pageRows())
        return "generation/codeplugEditorRows"
    }

    /**
     * The Zones body, when its section first opens and for its search (ADR-0051, decision 6), whose answer pushes the
     * Edits tab's address with the filters.
     */
    @GetMapping("/recipes/{id}/codeplug/edit/zones")
    fun zones(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestParam filters: Map<String, String>,
        model: Model,
        response: HttpServletResponse,
    ): String = panel(authentication, id, layer, filters, model, response, "generation/codeplugEditorZones")

    /** Adds a zone, clearing the Zones panel's search so the new zone shows (ADR-0051, decision 8). */
    @PostMapping("/recipes/{id}/codeplug/edit/zones")
    fun addZone(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam name: String,
        model: Model,
        response: HttpServletResponse,
    ): String {
        val filter = EditorFilter.of(filters).copy(zq = "")
        response.setHeader("HX-Push-Url", path(id, layer, filter))
        return changeLayout(authentication, id, layer, filter, model) { layout, _ -> layout.withZone(name) }
    }

    @PostMapping("/recipes/{id}/codeplug/edit/zones/{zoneId}/name")
    fun renameZone(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable zoneId: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam name: String,
        model: Model,
    ): String = changeLayout(authentication, id, layer, EditorFilter.of(filters), model) { layout, _ -> layout.renamed(zoneId, name) }

    @PostMapping("/recipes/{id}/codeplug/edit/zones/{zoneId}/move")
    fun moveZone(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable zoneId: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam delta: Int,
        model: Model,
    ): String = changeLayout(authentication, id, layer, EditorFilter.of(filters), model) { layout, _ -> layout.zoneMoved(zoneId, delta) }

    @PostMapping("/recipes/{id}/codeplug/edit/zones/{zoneId}/remove")
    fun removeZone(authentication: Authentication, @PathVariable id: Long, @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String, @PathVariable zoneId: String, @RequestParam filters: Map<String, String>, model: Model): String =
        changeLayout(authentication, id, layer, EditorFilter.of(filters), model) { layout, _ -> layout.withoutZone(zoneId) }

    /** Undoes one part of a zone: `field=name` or `field=channels`, back to the transforms'. */
    @PostMapping("/recipes/{id}/codeplug/edit/zones/{zoneId}/undo")
    fun undoZone(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable zoneId: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam field: String,
        model: Model,
    ): String = changeLayout(authentication, id, layer, EditorFilter.of(filters), model) { layout, original ->
        when (field) {
            "name" -> layout.nameUndone(zoneId, original)
            "channels" -> layout.channelsUndone(zoneId, original)
            else -> throw CodeplugEditException(mapOf(field to "is not a part of a zone to undo"))
        }
    }

    /** Moves a channel back to the transforms' zone for it. */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/zone/undo")
    fun undoChannelZone(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable channelId: String,
        @RequestParam filters: Map<String, String>,
        model: Model,
    ): String = changeLayout(authentication, id, layer, EditorFilter.of(filters), model) { layout, original -> layout.zoneUndone(channelId, original) }

    /** The Scan lists body (ADR-0050), when its section first opens and for its search, as [zones]. */
    @GetMapping("/recipes/{id}/codeplug/edit/scan-lists")
    fun scanLists(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestParam filters: Map<String, String>,
        model: Model,
        response: HttpServletResponse,
    ): String = panel(authentication, id, layer, filters, model, response, "generation/codeplugEditorScanLists")

    /** Adds a scan list, clearing the Scan lists panel's search so the new list shows. */
    @PostMapping("/recipes/{id}/codeplug/edit/scan-lists")
    fun addScanList(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam name: String,
        model: Model,
        response: HttpServletResponse,
    ): String {
        val filter = EditorFilter.of(filters).copy(sq = "")
        response.setHeader("HX-Push-Url", path(id, layer, filter))
        return changeScanLayout(authentication, id, layer, filter, model) { it.withList(name) }
    }

    /** A panel's body as [view] renders it, with the filters, pushing the Edits tab's address with them. */
    private fun panel(authentication: Authentication, id: Long, layer: String, filters: Map<String, String>, model: Model, response: HttpServletResponse, view: String): String {
        val editor = codeplugEditService.editor(viewer(authentication), id, layer)
        val filter = editor.filter(EditorFilter.of(filters))
        model.addAttribute("editor", editor)
        model.addAttribute("filter", filter)
        model.addAttribute("errors", emptyMap<String, String>())
        response.setHeader("HX-Push-Url", path(id, layer, filter))
        return view
    }

    @PostMapping("/recipes/{id}/codeplug/edit/scan-lists/{listId}/name")
    fun renameScanList(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable listId: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam name: String,
        model: Model,
    ): String = changeScanLayout(authentication, id, layer, EditorFilter.of(filters), model) { it.renamed(listId, name) }

    @PostMapping("/recipes/{id}/codeplug/edit/scan-lists/{listId}/move")
    fun moveScanList(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable listId: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam delta: Int,
        model: Model,
    ): String = changeScanLayout(authentication, id, layer, EditorFilter.of(filters), model) { it.listMoved(listId, delta) }

    @PostMapping("/recipes/{id}/codeplug/edit/scan-lists/{listId}/remove")
    fun removeScanList(authentication: Authentication, @PathVariable id: Long, @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String, @PathVariable listId: String, @RequestParam filters: Map<String, String>, model: Model): String =
        changeScanLayout(authentication, id, layer, EditorFilter.of(filters), model) { it.withoutList(listId) }

    /** Drops the scan list layout, so the transforms' scan lists show again. */
    @PostMapping("/recipes/{id}/codeplug/edit/scan-lists/undo")
    fun undoScanLists(authentication: Authentication, @PathVariable id: Long, @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String, @RequestParam filters: Map<String, String>, model: Model): String {
        val viewer = viewer(authentication)
        codeplugEditService.undoScanLayout(viewer, id, layer)
        return scanChanged(viewer, id, layer, EditorFilter.of(filters), model)
    }

    /**
     * Moves a channel out of scan list `from` (an id; empty for none) to the end of the list named `to`, in any case,
     * a new list when none has that name (empty for none). Only with a scan list layout; without one, the cell saves
     * the channel's scan list field.
     */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/scan-list")
    fun moveToScanList(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable channelId: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam(defaultValue = "") from: String,
        @RequestParam(defaultValue = "") to: String,
        model: Model,
    ): String = changeScanLayout(authentication, id, layer, EditorFilter.of(filters), model) { it.channelMoved(channelId, from.ifEmpty { null }, to) }

    /** Moves a channel up or down within the scan list the filter shows. */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/scan-list/move")
    fun moveInScanList(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable channelId: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam delta: Int,
        model: Model,
    ): String = changeScanLayout(authentication, id, layer, EditorFilter.of(filters), model) {
        val zone = EditorFilter.of(filters).zone
        val listId = zone.takeIf { f -> f.startsWith(CodeplugEditorView.SCAN) }?.removePrefix(CodeplugEditorView.SCAN)
            ?: throw CodeplugEditException(mapOf("zone" to "shows no scan list"))
        it.channelMovedWithin(listId, channelId, delta)
    }

    /** Removes every channel field edit and hidden channel, keeping the zones, then reloads the page. */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/undo")
    fun undoChannels(authentication: Authentication, @PathVariable id: Long, @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String, response: HttpServletResponse): String {
        codeplugEditService.undoChannels(viewer(authentication), id, layer)
        response.setHeader("HX-Redirect", path(id, layer))
        return "ui/nothing"
    }

    /** Drops the zone layout, so the transforms' zones show again. */
    @PostMapping("/recipes/{id}/codeplug/edit/zones/undo")
    fun undoZones(authentication: Authentication, @PathVariable id: Long, @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String, @RequestParam filters: Map<String, String>, model: Model): String {
        val viewer = viewer(authentication)
        codeplugEditService.undoLayout(viewer, id, layer)
        return changed(viewer, id, layer, EditorFilter.of(filters), model)
    }

    /**
     * Moves a channel out of zone `from` (an id; empty for no zone) to the end of the zone named
     * `to`, in any case (empty for no zone): zone names are unique, and the grid offers them by name.
     */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/zone")
    fun moveToZone(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable channelId: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam(defaultValue = "") from: String,
        @RequestParam(defaultValue = "") to: String,
        model: Model,
    ): String = changeLayout(authentication, id, layer, EditorFilter.of(filters), model) { layout, _ ->
        val name = to.trim()
        val target = if (name.isEmpty()) null else layout.zones.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
            ?: throw CodeplugEditException(mapOf("zone" to "\"$name\" is not one of the zones: add it first"))
        layout.channelMoved(channelId, from.ifEmpty { null }, target)
    }

    /** Moves a channel up or down within the zone the filter shows. */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/move")
    fun moveInZone(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable channelId: String,
        @RequestParam filters: Map<String, String>,
        @RequestParam delta: Int,
        model: Model,
    ): String = changeLayout(authentication, id, layer, EditorFilter.of(filters), model) { layout, _ ->
        layout.channelMovedWithin(EditorFilter.of(filters).zone, channelId, delta)
    }

    /** Saves the cells sent as `f.<field>`; an empty scan list means none. The row comes back, with any refusal on its cells. */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}")
    fun save(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable channelId: String,
        @RequestParam params: Map<String, String>,
        model: Model,
    ): String {
        val filter = EditorFilter.of(params)
        val viewer = viewer(authentication)
        val fields = params.filterKeys { it.startsWith(FIELD) }.map { (key, value) ->
            val field = key.removePrefix(FIELD)
            field to value.takeUnless { field in CHANNEL_CLEARABLE && it.isBlank() }
        }.toMap()
        val errors = try {
            codeplugEditService.setFields(viewer, id, layer, channelId, fields)
            emptyMap()
        } catch (e: CodeplugEditException) {
            e.errors
        }
        return row(viewer, id, layer, channelId, filter, model, errors)
    }

    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/undo")
    fun undo(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable channelId: String,
        @RequestParam field: String,
        @RequestParam filters: Map<String, String>,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        codeplugEditService.undo(viewer, id, layer, channelId, field)
        return row(viewer, id, layer, channelId, EditorFilter.of(filters), model)
    }

    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/hidden")
    fun hide(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable channelId: String,
        @RequestParam hidden: Boolean,
        @RequestParam filters: Map<String, String>,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        codeplugEditService.setHidden(viewer, id, layer, channelId, hidden)
        return row(viewer, id, layer, channelId, EditorFilter.of(filters), model)
    }

    /** Deletes the edits of a channel the codeplug no longer has, then reloads the page. */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/forget")
    fun forget(authentication: Authentication, @PathVariable id: Long, @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String, @PathVariable channelId: String, response: HttpServletResponse): String {
        codeplugEditService.forget(viewer(authentication), id, layer, channelId)
        response.setHeader("HX-Redirect", path(id, layer))
        return "ui/nothing"
    }

    /** The Add a channel form for the kind chosen, keeping what was typed. */
    @GetMapping("/recipes/{id}/codeplug/edit/added/form")
    fun addForm(authentication: Authentication, @PathVariable id: Long, @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String, @RequestParam params: Map<String, String>, model: Model): String {
        val editor = codeplugEditService.editor(viewer(authentication), id, layer)
        if (!editor.owned) throw NoSuchElementException("not the viewer's recipe")
        model.addAttribute("editor", editor)
        model.addAttribute("filter", editor.filter(EditorFilter.of(params)))
        model.addAttribute("values", params - FILTER_KEYS - "layer")
        return "generation/codeplugEditorAdd"
    }

    /**
     * Adds a channel from the Add a channel form: its fields, and `addTo`, the name of the zone it
     * goes to (empty for none). Added, it comes back as an empty form with the grid and zones out of
     * band; refused, as the form as typed with each refusal on its field.
     */
    @PostMapping("/recipes/{id}/codeplug/edit/added")
    fun add(authentication: Authentication, @PathVariable id: Long, @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String, @RequestParam params: Map<String, String>, model: Model): String {
        val viewer = viewer(authentication)
        val filter = EditorFilter.of(params)
        val before = codeplugEditService.editor(viewer, id, layer)
        if (!before.owned) throw NoSuchElementException("not the viewer's recipe")
        val zoneName = params["addTo"].orEmpty().trim()
        val errors = try {
            val zoneId = if (zoneName.isEmpty()) null else before.layout.zones.firstOrNull { it.name.equals(zoneName, ignoreCase = true) }?.id
                ?: throw CodeplugEditException(mapOf("addTo" to "\"$zoneName\" is not one of the zones: add it first"))
            codeplugEditService.add(viewer, id, layer, params.filterKeys { it in ADDED_FIELDS }, zoneId)
            emptyMap()
        } catch (e: CodeplugEditException) {
            e.errors.mapKeys { (key, _) -> if (key == "zone") "addTo" else key }
        }
        if (errors.isNotEmpty()) {
            model.addAttribute("editor", before)
            model.addAttribute("filter", before.filter(filter))
            model.addAttribute("values", params - FILTER_KEYS - "layer")
            model.addAttribute("errors", errors)
            return "generation/codeplugEditorAdd"
        }
        val editor = codeplugEditService.editor(viewer, id, layer)
        model.addAttribute("editor", editor)
        model.addAttribute("filter", editor.filter(filter))
        // The next channel likely shares the kind, zone and network; the rest starts empty.
        model.addAttribute("values", params.filterKeys { it in setOf("kind", "addTo", "network") })
        model.addAttribute("added", params["name"]?.trim())
        model.addAttribute("pageRows", pageRows())
        model.addAttribute("refresh", true)
        return "generation/codeplugEditorAdd"
    }

    /** Removes a channel added by hand, then sends back the zones and grid. */
    @PostMapping("/recipes/{id}/codeplug/edit/added/{channelId}/remove")
    fun removeAdded(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable channelId: String,
        @RequestParam filters: Map<String, String>,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        codeplugEditService.removeAdded(viewer, id, layer, channelId)
        return changed(viewer, id, layer, EditorFilter.of(filters), model)
    }

    /**
     * Sets the radio's own radio-only settings (ADR-0047) sent as `s.<key>`, blank clearing one, then
     * sends back the zones and grid, whose inherited values follow, with the radio's section out of band.
     */
    @PostMapping("/recipes/{id}/codeplug/edit/settings/radio")
    fun setRadioSettings(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestParam params: Map<String, String>,
        model: Model,
    ): String = changeSettings(authentication, id, layer, SettingsLevel.RADIO, null, params, model)

    /** Sets zone [zoneId]'s own radio-only settings, as [setRadioSettings] does; its settings stay open. */
    @PostMapping("/recipes/{id}/codeplug/edit/settings/zones/{zoneId}")
    fun setZoneSettings(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable zoneId: String,
        @RequestParam params: Map<String, String>,
        model: Model,
    ): String = changeSettings(authentication, id, layer, SettingsLevel.ZONE, zoneId, params, model)

    /** Sets a channel's own radio-only settings sent as `s.<key>`; the row comes back with its settings open. */
    @PostMapping("/recipes/{id}/codeplug/edit/channels/{channelId}/settings")
    fun setChannelSettings(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @PathVariable channelId: String,
        @RequestParam params: Map<String, String>,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val errors = setSettings(viewer, id, layer, SettingsLevel.CHANNEL, channelId, params)
        model.addAttribute("settingsOpen", true)
        return row(viewer, id, layer, channelId, EditorFilter.of(params), model, errors)
    }

    @PostMapping("/recipes/{id}/codeplug/edit/reset")
    fun reset(authentication: Authentication, @PathVariable id: Long, @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String, response: HttpServletResponse): String {
        codeplugEditService.reset(viewer(authentication), id, layer)
        response.setHeader("HX-Redirect", path(id, layer))
        return "ui/nothing"
    }

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(response: HttpServletResponse) = response.sendError(HttpStatus.NOT_FOUND.value())

    /** A bad undo field or channel id: only hand-made requests send one. */
    @ExceptionHandler(CodeplugEditException::class)
    fun refused(response: HttpServletResponse) = response.sendError(HttpStatus.BAD_REQUEST.value())

    private fun row(viewer: Account, id: Long, layer: String, channelId: String, filter: EditorFilter, model: Model, errors: Map<String, String> = emptyMap()): String {
        val editor = codeplugEditService.editor(viewer, id, layer)
        val row = editor.rows.firstOrNull { it.channel.id == channelId } ?: throw NoSuchElementException("no channel $channelId")
        model.addAttribute("editor", editor)
        model.addAttribute("row", row.copy(errors = errors))
        model.addAttribute("filter", editor.filter(filter))
        // The Channels section's "edited" and its undo follow the row, out of band.
        model.addAttribute("oob", true)
        return "generation/codeplugEditorRow"
    }

    private fun changeSettings(
        authentication: Authentication,
        id: Long,
        layer: String,
        level: SettingsLevel,
        zoneId: String?,
        params: Map<String, String>,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val errors = setSettings(viewer, id, layer, level, zoneId, params)
        model.addAttribute("settingErrors", errors)
        model.addAttribute("openSettings", zoneId)
        return changed(viewer, id, layer, EditorFilter.of(params), model)
    }

    /** Saves the settings sent as `s.<key>`, blank clearing one; the refusals by `setting.<key>`, none when saved. */
    private fun setSettings(viewer: Account, id: Long, layer: String, level: SettingsLevel, levelId: String?, params: Map<String, String>): Map<String, String> {
        // Only a hand-made request sends settings for the common layer, which has none.
        if (layer == CodeplugEdits.COMMON) throw NoSuchElementException("the common layer has no radio-only settings")
        val values = params.filterKeys { it.startsWith(SETTING) }.map { (key, value) -> key.removePrefix(SETTING) to value.trim().ifEmpty { null } }.toMap()
        return try {
            codeplugEditService.setSettings(viewer, id, layer, level, levelId, values)
            emptyMap()
        } catch (e: CodeplugEditException) {
            e.errors.mapKeys { (key, _) -> "setting.$key" }
        }
    }

    /** Applies [change] to the zone layout and sends back the zones and grid, with its refusal if any. */
    private fun changeLayout(authentication: Authentication, id: Long, layer: String, filter: EditorFilter, model: Model, change: (ZoneLayout, ZoneLayout) -> ZoneLayout): String {
        val viewer = viewer(authentication)
        val errors = try {
            codeplugEditService.changeLayout(viewer, id, layer, change)
            emptyMap()
        } catch (e: CodeplugEditException) {
            e.errors
        }
        return changed(viewer, id, layer, filter, model, errors)
    }

    /** Applies [change] to the scan list layout and sends back the scan lists and grid, with its refusal if any. */
    private fun changeScanLayout(authentication: Authentication, id: Long, layer: String, filter: EditorFilter, model: Model, change: (ScanListLayout) -> ScanListLayout): String {
        val viewer = viewer(authentication)
        val errors = try {
            codeplugEditService.changeScanLayout(viewer, id, layer, change)
            emptyMap()
        } catch (e: CodeplugEditException) {
            e.errors
        }
        return scanChanged(viewer, id, layer, filter, model, errors)
    }

    private fun scanChanged(viewer: Account, id: Long, layer: String, filter: EditorFilter, model: Model, errors: Map<String, String> = emptyMap()): String {
        val editor = codeplugEditService.editor(viewer, id, layer)
        model.addAttribute("editor", editor)
        model.addAttribute("filter", editor.filter(filter))
        model.addAttribute("pageRows", pageRows())
        model.addAttribute("errors", errors)
        return "generation/codeplugEditorScanChanged"
    }

    private fun changed(viewer: Account, id: Long, layer: String, filter: EditorFilter, model: Model, errors: Map<String, String> = emptyMap()): String {
        val editor = codeplugEditService.editor(viewer, id, layer)
        model.addAttribute("editor", editor)
        model.addAttribute("filter", editor.filter(filter))
        model.addAttribute("pageRows", pageRows())
        model.addAttribute("errors", errors)
        return "generation/codeplugEditorChanged"
    }

    /** The Edits tab's address for [layer] with [filter]: the common layer's has no `layer`. */
    private fun path(id: Long, layer: String, filter: EditorFilter = EditorFilter()): String {
        val query = listOfNotNull(
            if (layer == CodeplugEdits.COMMON) null else "layer=" + URLEncoder.encode(layer, Charsets.UTF_8),
            filter.address().ifEmpty { null },
        ).joinToString("&")
        return "/recipes/$id/edits" + if (query.isEmpty()) "" else "?$query"
    }

    private fun pageRows(): Int = generationService.datafill().editorPageRows

    private fun viewer(authentication: Authentication): Account = accountService.currentAccount(LoginIdentity.of(authentication))

    private companion object {
        const val FIELD = "f."
        const val SETTING = "s."

        /** The request parameters [EditorFilter] reads, which are not an added channel's fields. */
        val FILTER_KEYS = setOf("zone", "q", "region", "mode", "band", "status", "zq", "sq")
    }
}
