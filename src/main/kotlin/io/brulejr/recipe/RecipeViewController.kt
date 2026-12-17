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

package io.brulejr.recipe

import io.brulejr.account.Account
import io.brulejr.account.AccountService
import io.brulejr.account.LoginIdentity
import io.brulejr.plugin.ParameterForm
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
import org.springframework.web.multipart.MultipartFile

@Controller
class RecipeViewController(
    private val recipeService: RecipeService,
    private val accountService: AccountService,
) {

    /** The viewer's recipes and those shared with them; a new one starts from New recipe (ADR-0048). */
    @GetMapping("/recipes")
    fun recipes(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        val viewer = viewer(authentication)
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("recipes", recipeService.listings(viewer))
        model.addAttribute("shared", recipeService.sharedWithMe(viewer))
        model.addAttribute("targetLabels", recipeService.targets().associate { it.value to it.label })
        return "recipe/recipes"
    }

    /** The new-recipe page: a name and targets, the first target offered to start with. */
    @GetMapping("/recipes/new")
    fun newRecipe(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        newModel(authentication, csrf, model, RecipeForm(targets = listOfNotNull(recipeService.targets().firstOrNull { it.on }?.value)), emptyMap())
        return NEW_RECIPE
    }

    @PostMapping("/recipes")
    fun create(
        authentication: Authentication,
        csrf: CsrfToken,
        @ModelAttribute form: RecipeForm,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        // Only the name and targets come from the form; the selection starts from the defaults and is
        // chosen next, on the new recipe's Selection tab.
        val result = recipeService.create(viewer(authentication), RecipeForm.NEW.copy(name = form.name, targets = form.targets))
        result.recipe?.let { return redirect(htmx, response, "/recipes/${it.id}/selection?created=true") }
        newModel(authentication, csrf, model, form, result.errors)
        return if (htmx == null) NEW_RECIPE else "recipe/newRecipeForm"
    }

    /** The new-recipe form with a target added, removed or moved; nothing is saved yet. */
    @PostMapping("/recipes/targets")
    fun changeNewTargets(
        authentication: Authentication,
        csrf: CsrfToken,
        @ModelAttribute form: RecipeForm,
        @RequestParam op: String,
        @RequestParam(required = false) index: Int?,
        @RequestParam(required = false) addTarget: String?,
        model: Model,
    ): String {
        newModel(authentication, csrf, model, recipeService.changeTargets(form, op, index, addTarget), emptyMap())
        return "recipe/newRecipeForm"
    }

    /**
     * Adds, moves or removes one of a recipe's targets, saved at once (ADR-0048, decision 6); for htmx, the Targets tab's
     * content again with the header out of band.
     */
    @PostMapping("/recipes/{id}/targets")
    fun changeTargets(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam op: String,
        @RequestParam(required = false) index: Int?,
        @RequestParam(required = false) addTarget: String?,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val result = recipeService.changeSavedTargets(viewer, id, op, index, addTarget)
        if (htmx == null) return redirect(null, response, "/recipes/$id/targets")
        targetsModel(authentication, csrf, result.recipe ?: recipeService.recipe(viewer, id), model)
        model.addAttribute("targetError", result.errors["targets"])
        return "recipe/targetsChanged"
    }

    /**
     * The viewer's own recipe on its Overview tab (ADR-0048), or a recipe shared with them, read-only
     * (ADR-0039). After a copy, [unseen] and [files] say what the copy left out.
     */
    @GetMapping("/recipes/{id}")
    fun recipe(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam(required = false) copied: Boolean?,
        @RequestParam(required = false) unseen: Int?,
        @RequestParam(required = false) files: List<String>?,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val recipe = ownRecipe(viewer, id) ?: return sharedView(authentication, csrf, viewer, id, null, model)
        overviewModel(authentication, csrf, viewer, recipe, model)
        if (copied == true) model.addAttribute("copied", recipeService.leftOutNotes(unseen ?: 0, files.orEmpty()))
        return OVERVIEW
    }

    /** The Selection tab, named Sources: the recipe's name, sources and contacts (ADR-0048, amendment for 13f). */
    @GetMapping("/recipes/{id}/selection")
    fun selectionTab(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam(required = false) created: Boolean?,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val recipe = ownRecipe(viewer, id) ?: return sharedView(authentication, csrf, viewer, id, null, model, "selection")
        selectionModel(authentication, csrf, viewer, recipe, RecipeForm.of(recipe), emptyMap(), model)
        model.addAttribute("preview", recipeService.preview(viewer, recipe))
        model.addAttribute("created", created == true)
        return SELECTION
    }

    /** The Selection form as saved: its Cancel (ADR-0048). */
    @GetMapping("/recipes/{id}/selection/form")
    fun selectionForm(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        model: Model,
    ): String {
        if (htmx == null) return "redirect:/recipes/$id/selection"
        val viewer = viewer(authentication)
        val recipe = recipeService.recipe(viewer, id)
        selectionModel(authentication, csrf, viewer, recipe, RecipeForm.of(recipe), emptyMap(), model)
        return SELECTION_FORM
    }

    /** The Filters tab: places, networks and modes, channel defaults (ADR-0048, amendment for 13f). */
    @GetMapping("/recipes/{id}/filters")
    fun filtersTab(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String {
        val viewer = viewer(authentication)
        val recipe = ownRecipe(viewer, id) ?: return sharedView(authentication, csrf, viewer, id, null, model, "filters")
        filtersModel(authentication, csrf, recipe, RecipeForm.of(recipe), emptyMap(), model)
        model.addAttribute("preview", recipeService.preview(viewer, recipe))
        return FILTERS
    }

    /** The Filters form as saved: its Cancel. */
    @GetMapping("/recipes/{id}/filters/form")
    fun filtersForm(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        model: Model,
    ): String {
        if (htmx == null) return "redirect:/recipes/$id/filters"
        val recipe = recipeService.recipe(viewer(authentication), id)
        filtersModel(authentication, csrf, recipe, RecipeForm.of(recipe), emptyMap(), model)
        return FILTERS_FORM
    }

    /** Saves the Filters form's fields, keeping the rest of the recipe as saved. */
    @PostMapping("/recipes/{id}/filters")
    fun updateFilters(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @ModelAttribute form: RecipeForm,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val recipe = recipeService.recipe(viewer, id)
        val merged = RecipeForm.of(recipe).withFilters(form)
        val result = recipeService.update(viewer, id, merged)
        val saved = result.recipe
        if (saved != null) {
            if (htmx == null) return redirect(null, response, "/recipes/$id/filters")
            filtersModel(authentication, csrf, saved, RecipeForm.of(saved), emptyMap(), model)
            model.addAttribute("preview", recipeService.preview(viewer, saved))
            return "recipe/filtersSaved"
        }
        filtersModel(authentication, csrf, recipe, merged, result.errors, model)
        if (htmx != null) return FILTERS_FORM
        model.addAttribute("preview", recipeService.preview(viewer, recipe))
        return FILTERS
    }

    /** The Transforms tab: the chain, with the Codeplug beside it (ADR-0048); [edit] opens that step's settings. */
    @GetMapping("/recipes/{id}/transforms")
    fun transformsTab(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam(required = false) edit: Int?,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val recipe = ownRecipe(viewer, id) ?: return sharedView(authentication, csrf, viewer, id, null, model, "transforms")
        transformsModel(authentication, csrf, recipe, model)
        if (edit != null) editStep(recipe, edit, model)
        return TRANSFORMS
    }

    /** The chain with no step open: Cancel in a step's settings (ADR-0048). */
    @GetMapping("/recipes/{id}/transforms/chain")
    fun transformChain(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        model: Model,
    ): String {
        if (htmx == null) return "redirect:/recipes/$id/transforms"
        transformsModel(authentication, csrf, recipeService.recipe(viewer(authentication), id), model)
        return "recipe/transforms"
    }

    /** The chain with one step's settings open: its Edit (ADR-0048). */
    @GetMapping("/recipes/{id}/transforms/{index}")
    fun editTransform(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @PathVariable index: Int,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        model: Model,
    ): String {
        if (htmx == null) return "redirect:/recipes/$id/transforms?edit=$index"
        val recipe = recipeService.recipe(viewer(authentication), id)
        transformsModel(authentication, csrf, recipe, model)
        editStep(recipe, index, model)
        return "recipe/transforms"
    }

    /** The Targets tab: the target list, then one target's settings and files, [target] or the first (ADR-0048). */
    @GetMapping("/recipes/{id}/targets")
    fun targetsTab(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam(required = false) target: String?,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val recipe = ownRecipe(viewer, id) ?: return sharedView(authentication, csrf, viewer, id, null, model, "targets")
        targetsModel(authentication, csrf, recipe, model)
        model.addAttribute("selected", target)
        return TARGETS
    }

    /** One target's settings and files, as saved: its pill, and Cancel in its settings (ADR-0048). */
    @GetMapping("/recipes/{id}/target-settings")
    fun targetSettings(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam target: String,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        model: Model,
    ): String {
        if (htmx == null) return "redirect:/recipes/$id/targets?target=$target"
        targetsModel(authentication, csrf, recipeService.recipe(viewer(authentication), id), model)
        model.addAttribute("selected", target)
        return "recipe/targetSettings"
    }

    /** The Sharing tab: who the recipe is shared with (ADR-0048). */
    @GetMapping("/recipes/{id}/sharing")
    fun sharingTab(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String {
        val viewer = viewer(authentication)
        // A recipe shared with the viewer has no Sharing tab (ADR-0048, decision 8): its Overview instead.
        val recipe = ownRecipe(viewer, id) ?: return recipeService.shared(viewer, id)?.let { "redirect:/recipes/$id" }
            ?: throw NoSuchElementException("no recipe $id")
        sharingModel(authentication, csrf, recipe, recipeService.shares(viewer, id), null, model)
        return SHARING
    }

    /** Copies a recipe shared with the viewer into their own recipes and opens the copy. */
    @PostMapping("/recipes/{id}/copy")
    fun copy(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val copy = try {
            recipeService.copy(viewer, id)
        } catch (e: IllegalArgumentException) {
            return sharedView(authentication, csrf, viewer, id, e.message, model)
        }
        val query = buildList {
            add("copied=true")
            if (copy.unseenSources > 0) add("unseen=${copy.unseenSources}")
            // Targets are `plugin/profile` ids, which need no escaping in a query.
            copy.filesLeftOut.forEach { add("files=$it") }
        }.joinToString("&")
        return redirect(htmx, response, "/recipes/${copy.recipe.id}?$query")
    }

    /** Shares the viewer's recipe with a user; the Sharing card for htmx. */
    @PostMapping("/recipes/{id}/shares")
    fun share(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, @RequestParam username: String, model: Model): String =
        sharing(authentication, csrf, id, model) { viewer -> recipeService.share(viewer, id, username) }

    @PostMapping("/recipes/{id}/shares/delete")
    fun unshare(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, @RequestParam username: String, model: Model): String =
        sharing(authentication, csrf, id, model) { viewer -> recipeService.unshare(viewer, id, username) }

    @PostMapping("/recipes/{id}")
    fun update(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @ModelAttribute form: RecipeForm,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        // The Sources form posts only its own fields: the filters are on the Filters tab and the targets on the
        // Targets tab, each saved there (ADR-0048, decision 6 and the amendment for 13f).
        val merged = RecipeForm.of(recipeService.recipe(viewer, id)).withSources(form)
        val result = recipeService.update(viewer, id, merged)
        val saved = result.recipe
        if (saved != null) {
            if (htmx == null) return redirect(null, response, "/recipes/$id/selection")
            // The form stays on the tab, saying Saved; the counts and the header follow out of band (ADR-0048).
            selectionModel(authentication, csrf, viewer, saved, RecipeForm.of(saved), emptyMap(), model)
            model.addAttribute("preview", recipeService.preview(viewer, saved))
            return "recipe/selectionSaved"
        }
        val recipe = recipeService.recipe(viewer, id)
        selectionModel(authentication, csrf, viewer, recipe, merged, result.errors, model)
        if (htmx != null) return SELECTION_FORM
        model.addAttribute("preview", recipeService.preview(viewer, recipe))
        return SELECTION
    }

    /** Adds, moves or removes a transform; saved at once. */
    @PostMapping("/recipes/{id}/transforms")
    fun changeTransforms(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam op: String,
        @RequestParam(required = false) index: Int?,
        @RequestParam(required = false) addTransform: String?,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val recipe = recipeService.changeTransforms(viewer(authentication), id, op, index, addTransform)
        if (htmx == null) return redirect(null, response, "/recipes/$id/transforms")
        response.setHeader("HX-Trigger", CHAIN_CHANGED)
        // Any step left open is closed: the address no longer names one.
        response.setHeader("HX-Push-Url", "/recipes/$id/transforms")
        transformsModel(authentication, csrf, recipe, model)
        return "recipe/transforms"
    }

    /** Saves one transform's settings, or shows why they were refused. */
    @PostMapping("/recipes/{id}/transforms/{index}")
    fun saveTransform(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @PathVariable index: Int,
        request: HttpServletRequest,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val step = recipeService.recipe(viewer, id).spec.transforms.getOrNull(index) ?: throw NoSuchElementException("no transform $index")
        val specs = recipeService.transformChoices().firstOrNull { it.id == step.pluginId }?.parameters.orEmpty()
        val raw = ParameterForm.read(specs, request.parameterMap)
        val errors = recipeService.updateTransform(viewer, id, index, raw)
        if (htmx == null && errors.isEmpty()) return redirect(null, response, "/recipes/$id/transforms")
        transformsModel(authentication, csrf, recipeService.recipe(viewer, id), model)
        if (errors.isEmpty()) {
            // Saved: the step closes, its row showing the new settings, and the Codeplug reloads (ADR-0048).
            response.setHeader("HX-Trigger", CHAIN_CHANGED)
            response.setHeader("HX-Push-Url", "/recipes/$id/transforms")
            model.addAttribute("message", "Transform saved")
            return "recipe/transforms"
        }
        model.addAttribute("editIndex", index)
        model.addAttribute("editValues", raw)
        model.addAttribute("editErrors", errors)
        return if (htmx == null) TRANSFORMS else "recipe/transforms"
    }

    /** Saves one target's settings (ADR-0030), or shows why they were refused. */
    @PostMapping("/recipes/{id}/target-settings")
    fun saveTargetSettings(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam target: String,
        request: HttpServletRequest,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val view = recipeService.targetSettings(recipeService.recipe(viewer, id)).firstOrNull { it.target == target }
            ?: throw NoSuchElementException("no settings for $target")
        val raw = ParameterForm.read(view.values, request.parameterMap)
        val errors = recipeService.saveTargetSettings(viewer, id, target, raw)
        if (htmx == null && errors.isEmpty()) return redirect(null, response, "/recipes/$id/targets?target=$target")
        model.addAttribute("selected", target)
        model.addAttribute("settingsTarget", target)
        model.addAttribute("settingsValues", raw)
        model.addAttribute("settingsErrors", errors)
        model.addAttribute("settingsSaved", errors.isEmpty())
        model.addAttribute("message", if (errors.isEmpty()) "Settings saved" else null)
        return settingsView(authentication, csrf, viewer, id, htmx, model)
    }

    /** Keeps an uploaded file for one of a target's upload parameters, replacing the one before. */
    @PostMapping("/recipes/{id}/target-files")
    fun uploadTargetFile(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam target: String,
        @RequestParam key: String,
        @RequestParam(required = false) file: MultipartFile?,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        val error = try {
            if (file == null || file.isEmpty) "Choose a file to upload." else {
                file.inputStream.use { recipeService.uploadTargetFile(viewer, id, target, key, file.originalFilename, file.contentType, it) }
                null
            }
        } catch (e: IllegalArgumentException) {
            e.message?.replaceFirstChar { it.uppercase() } + "."
        }
        if (htmx == null && error == null) return redirect(null, response, "/recipes/$id/targets?target=$target")
        model.addAttribute("selected", target)
        model.addAttribute("fileErrors", if (error == null) emptyMap() else mapOf("$target $key" to error))
        model.addAttribute("message", if (error == null) "File uploaded" else null)
        return settingsView(authentication, csrf, viewer, id, htmx, model)
    }

    @PostMapping("/recipes/{id}/target-files/delete")
    fun deleteTargetFile(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @RequestParam target: String,
        @RequestParam key: String,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        recipeService.deleteTargetFile(viewer, id, target, key)
        if (htmx == null) return redirect(null, response, "/recipes/$id/targets?target=$target")
        model.addAttribute("selected", target)
        model.addAttribute("message", "File removed")
        return settingsView(authentication, csrf, viewer, id, htmx, model)
    }

    @PostMapping("/recipes/{id}/delete")
    fun delete(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestHeader("HX-Request", required = false) htmx: String?,
        response: HttpServletResponse,
    ): String {
        recipeService.delete(viewer(authentication), id)
        return redirect(htmx, response, "/recipes")
    }

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(response: HttpServletResponse) = response.sendError(HttpStatus.NOT_FOUND.value())

    private fun sharing(authentication: Authentication, csrf: CsrfToken, id: Long, model: Model, change: (Account) -> List<String>): String {
        val viewer = viewer(authentication)
        val recipe = recipeService.recipe(viewer, id)
        val (shares, error) = try {
            change(viewer) to null
        } catch (e: IllegalArgumentException) {
            recipeService.shares(viewer, id) to e.message
        }
        sharingModel(authentication, csrf, recipe, shares, error, model)
        return "recipe/sharing"
    }

    /**
     * A recipe someone shared with the viewer, on its [tab] read-only (ADR-0039, ADR-0048 decision 8), its counts and
     * Codeplug built from the viewer's own pool.
     */
    private fun sharedView(
        authentication: Authentication,
        csrf: CsrfToken,
        viewer: Account,
        id: Long,
        copyError: String?,
        model: Model,
        tab: String = "overview",
    ): String {
        val shared = recipeService.shared(viewer, id) ?: throw NoSuchElementException("no recipe $id")
        val recipe = shared.recipe
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("shared", shared)
        model.addAttribute("headerTargets", recipeService.targetPreviews(recipe))
        model.addAttribute("copyError", copyError)
        when (tab) {
            "selection" -> {
                val visible = recipeService.sources(viewer).associate { it.source.id to it.source.name }
                val selected = recipe.spec.selection.sourceIds
                model.addAttribute("preview", recipeService.preview(viewer, recipe))
                model.addAttribute("sourceNames", selected.mapNotNull { visible[it] })
                model.addAttribute("unseenSources", selected.count { it !in visible })
            }
            "transforms" -> model.addAttribute("transformNames", recipeService.transformChoices().associate { it.id to it.name })
            "targets" -> model.addAttribute("views", recipeService.targetSettings(recipe))
            else -> model.addAttribute("preview", recipeService.preview(viewer, recipe))
        }
        return "recipe/shared/" + (if (tab in SHARED_TABS) tab else "overview")
    }

    private fun newModel(authentication: Authentication, csrf: CsrfToken, model: Model, form: RecipeForm, errors: Map<String, String>) {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("targets", recipeService.targets())
        model.addAttribute("form", form)
        model.addAttribute("errors", errors)
    }

    private fun ownRecipe(viewer: Account, id: Long): Recipe? = runCatching { recipeService.recipe(viewer, id) }.getOrNull()

    /** What every tab's header needs (ADR-0048): the recipe and its targets' names, without selecting from the pool. */
    private fun frameModel(authentication: Authentication, csrf: CsrfToken, recipe: Recipe, model: Model) {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("recipe", recipe)
        model.addAttribute("headerTargets", recipeService.targetPreviews(recipe))
    }

    private fun overviewModel(authentication: Authentication, csrf: CsrfToken, viewer: Account, recipe: Recipe, model: Model) {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("recipe", recipe)
        model.addAttribute("preview", recipeService.preview(viewer, recipe))
        model.addAttribute("profileReady", !viewer.callsign.isNullOrBlank() && viewer.dmrId != null)
    }

    private fun selectionModel(
        authentication: Authentication,
        csrf: CsrfToken,
        viewer: Account,
        recipe: Recipe,
        form: RecipeForm,
        errors: Map<String, String>,
        model: Model,
    ) {
        frameModel(authentication, csrf, recipe, model)
        model.addAttribute("recipeId", recipe.id)
        model.addAttribute("form", form)
        model.addAttribute("saved", RecipeForm.of(recipe))
        model.addAttribute("errors", errors)
        model.addAttribute("sources", recipeService.sources(viewer))
    }

    private fun filtersModel(
        authentication: Authentication,
        csrf: CsrfToken,
        recipe: Recipe,
        form: RecipeForm,
        errors: Map<String, String>,
        model: Model,
    ) {
        frameModel(authentication, csrf, recipe, model)
        model.addAttribute("recipeId", recipe.id)
        model.addAttribute("form", form)
        model.addAttribute("saved", RecipeForm.of(recipe))
        model.addAttribute("errors", errors)
    }

    private fun transformsModel(authentication: Authentication, csrf: CsrfToken, recipe: Recipe, model: Model) {
        frameModel(authentication, csrf, recipe, model)
        model.addAttribute("choices", recipeService.transformChoices())
        model.addAttribute("offPlugins", recipeService.offPlugins())
    }

    /** Opens step [index]'s settings as saved, if it is a step with settings. */
    private fun editStep(recipe: Recipe, index: Int, model: Model) {
        val step = recipe.spec.transforms.getOrNull(index) ?: return
        model.addAttribute("editIndex", index)
        model.addAttribute("editValues", step.params)
    }

    private fun targetsModel(authentication: Authentication, csrf: CsrfToken, recipe: Recipe, model: Model) {
        frameModel(authentication, csrf, recipe, model)
        model.addAttribute("recipeId", recipe.id)
        model.addAttribute("targetValues", recipe.targets.map { it.value })
        model.addAttribute("choices", recipeService.targets())
        // Targets whose removal would take uploaded files or codeplug edits with it: removing one asks first.
        model.addAttribute("losing", recipeService.files(recipe).map { it.target }.toSet() + recipeService.editedCodeplugLayers(recipe))
        model.addAttribute("views", recipeService.targetSettings(recipe))
        model.addAttribute("maxFileMb", recipeService.datafill().maxFileSize.toMegabytes())
    }

    private fun sharingModel(authentication: Authentication, csrf: CsrfToken, recipe: Recipe, shares: List<String>, error: String?, model: Model) {
        frameModel(authentication, csrf, recipe, model)
        model.addAttribute("recipeId", recipe.id)
        model.addAttribute("recipeName", recipe.name)
        model.addAttribute("shares", shares)
        model.addAttribute("shareError", error)
    }

    /** The Target settings card for htmx; the Targets tab, with the card's state, otherwise. */
    private fun settingsView(authentication: Authentication, csrf: CsrfToken, viewer: Account, id: Long, htmx: String?, model: Model): String {
        targetsModel(authentication, csrf, recipeService.recipe(viewer, id), model)
        return if (htmx == null) TARGETS else "recipe/targetSettings"
    }

    /** htmx follows `HX-Redirect`; a plain form post gets an ordinary redirect. */
    private fun redirect(htmx: String?, response: HttpServletResponse, to: String): String {
        if (htmx == null) return "redirect:$to"
        response.setHeader("HX-Redirect", to)
        return "ui/nothing"
    }

    private fun viewer(authentication: Authentication): Account = accountService.currentAccount(LoginIdentity.of(authentication))

    private companion object {
        val SHARED_TABS = setOf("overview", "selection", "filters", "transforms", "targets")

        const val NEW_RECIPE = "recipe/newRecipe"
        const val OVERVIEW = "recipe/tab/overview"
        const val SELECTION = "recipe/tab/selection"
        const val SELECTION_FORM = "recipe/selectionForm"
        const val FILTERS = "recipe/tab/filters"
        const val FILTERS_FORM = "recipe/filtersForm"
        const val TRANSFORMS = "recipe/tab/transforms"
        const val TARGETS = "recipe/tab/targets"
        const val SHARING = "recipe/tab/sharing"

        /** Asks the page's Codeplug card to reload, as the transform chain changed (ADR-0032). */
        const val CHAIN_CHANGED = """{"recipe-chain-changed": {"target": "#codeplug-preview"}}"""
    }
}
