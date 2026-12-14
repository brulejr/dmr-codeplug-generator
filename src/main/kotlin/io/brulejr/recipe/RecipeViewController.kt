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

    @GetMapping("/recipes")
    fun recipes(authentication: Authentication, csrf: CsrfToken, model: Model): String {
        recipesModel(authentication, csrf, model, RecipeForm.NEW.copy(targets = listOfNotNull(recipeService.targets().firstOrNull()?.value)), emptyMap())
        return "recipe/recipes"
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
        val result = recipeService.create(viewer(authentication), form)
        result.recipe?.let { return redirect(htmx, response, "/recipes/${it.id}") }
        recipesModel(authentication, csrf, model, form, result.errors)
        return if (htmx == null) "recipe/recipes" else "recipe/recipeForm"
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
        recipesModel(authentication, csrf, model, recipeService.changeTargets(form, op, index, addTarget), emptyMap())
        return "recipe/recipeForm"
    }

    /** A recipe's form with a target added, removed or moved; saved only with the form. */
    @PostMapping("/recipes/{id}/targets")
    fun changeTargets(
        authentication: Authentication,
        csrf: CsrfToken,
        @PathVariable id: Long,
        @ModelAttribute form: RecipeForm,
        @RequestParam op: String,
        @RequestParam(required = false) index: Int?,
        @RequestParam(required = false) addTarget: String?,
        model: Model,
    ): String {
        val viewer = viewer(authentication)
        recipeModel(authentication, csrf, viewer, recipeService.recipe(viewer, id), model)
        model.addAttribute("form", recipeService.changeTargets(form, op, index, addTarget))
        model.addAttribute("errors", emptyMap<String, String>())
        return "recipe/recipeForm"
    }

    @GetMapping("/recipes/{id}")
    fun recipe(authentication: Authentication, csrf: CsrfToken, @PathVariable id: Long, model: Model): String {
        val viewer = viewer(authentication)
        val recipe = recipeService.recipe(viewer, id)
        recipeModel(authentication, csrf, viewer, recipe, model)
        model.addAttribute("form", RecipeForm.of(recipe))
        model.addAttribute("errors", emptyMap<String, String>())
        return "recipe/recipe"
    }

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
        val result = recipeService.update(viewer, id, form)
        // A saved recipe changes the page's title and preview, so the whole page is reloaded.
        if (result.recipe != null) return redirect(htmx, response, "/recipes/$id")
        recipeModel(authentication, csrf, viewer, recipeService.recipe(viewer, id), model)
        model.addAttribute("form", form)
        model.addAttribute("errors", result.errors)
        return if (htmx == null) "recipe/recipe" else "recipe/recipeForm"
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
        if (htmx == null) return redirect(null, response, "/recipes/$id")
        response.setHeader("HX-Trigger", CHAIN_CHANGED)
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
        if (htmx == null && errors.isEmpty()) return redirect(null, response, "/recipes/$id")
        val recipe = recipeService.recipe(viewer, id)
        if (htmx == null) {
            recipeModel(authentication, csrf, viewer, recipe, model)
            model.addAttribute("form", RecipeForm.of(recipe))
            model.addAttribute("errors", emptyMap<String, String>())
        } else {
            if (errors.isEmpty()) response.setHeader("HX-Trigger", CHAIN_CHANGED)
            transformsModel(authentication, csrf, recipe, model)
        }
        model.addAttribute("editIndex", index)
        model.addAttribute("editValues", raw)
        model.addAttribute("editErrors", errors)
        model.addAttribute("message", if (errors.isEmpty()) "Transform saved" else null)
        return if (htmx == null) "recipe/recipe" else "recipe/transforms"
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
        if (htmx == null && errors.isEmpty()) return redirect(null, response, "/recipes/$id")
        model.addAttribute("settingsTarget", target)
        model.addAttribute("settingsValues", raw)
        model.addAttribute("settingsErrors", errors)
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
        if (htmx == null && error == null) return redirect(null, response, "/recipes/$id")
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
        if (htmx == null) return redirect(null, response, "/recipes/$id")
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

    private fun recipesModel(authentication: Authentication, csrf: CsrfToken, model: Model, form: RecipeForm, errors: Map<String, String>) {
        val viewer = viewer(authentication)
        val targets = recipeService.targets()
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("recipes", recipeService.recipes(viewer))
        model.addAttribute("targetLabels", targets.associate { it.value to it.label })
        model.addAttribute("targets", targets)
        model.addAttribute("sources", recipeService.sources(viewer))
        model.addAttribute("form", form)
        model.addAttribute("errors", errors)
        model.addAttribute("action", "/recipes")
        model.addAttribute("targetsAction", "/recipes/targets")
        model.addAttribute("submitLabel", "Create")
    }

    private fun recipeModel(authentication: Authentication, csrf: CsrfToken, viewer: Account, recipe: Recipe, model: Model) {
        val targets = recipeService.targets()
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("recipe", recipe)
        model.addAttribute("preview", recipeService.preview(viewer, recipe))
        model.addAttribute("targets", targets)
        model.addAttribute("sources", recipeService.sources(viewer))
        model.addAttribute("profileReady", !viewer.callsign.isNullOrBlank() && viewer.dmrId != null)
        model.addAttribute("action", "/recipes/${recipe.id}")
        model.addAttribute("targetsAction", "/recipes/${recipe.id}/targets")
        model.addAttribute("transformChoices", recipeService.transformChoices())
        model.addAttribute("offPlugins", recipeService.offPlugins())
        model.addAttribute("targetSettings", recipeService.targetSettings(recipe))
        model.addAttribute("maxFileMb", recipeService.datafill().maxFileSize.toMegabytes())
        model.addAttribute("submitLabel", "Save")
    }

    /** The Target settings card for htmx; the whole recipe page, with the card's state, otherwise. */
    private fun settingsView(authentication: Authentication, csrf: CsrfToken, viewer: Account, id: Long, htmx: String?, model: Model): String {
        val recipe = recipeService.recipe(viewer, id)
        if (htmx == null) {
            recipeModel(authentication, csrf, viewer, recipe, model)
            model.addAttribute("form", RecipeForm.of(recipe))
            model.addAttribute("errors", emptyMap<String, String>())
            return "recipe/recipe"
        }
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("recipeId", recipe.id)
        model.addAttribute("views", recipeService.targetSettings(recipe))
        model.addAttribute("maxFileMb", recipeService.datafill().maxFileSize.toMegabytes())
        return "recipe/targetSettings"
    }

    private fun transformsModel(authentication: Authentication, csrf: CsrfToken, recipe: Recipe, model: Model) {
        model.addAttribute("page", PageContext.of(authentication, csrf))
        model.addAttribute("recipe", recipe)
        model.addAttribute("choices", recipeService.transformChoices())
        model.addAttribute("offPlugins", recipeService.offPlugins())
    }

    /** htmx follows `HX-Redirect`; a plain form post gets an ordinary redirect. */
    private fun redirect(htmx: String?, response: HttpServletResponse, to: String): String {
        if (htmx == null) return "redirect:$to"
        response.setHeader("HX-Redirect", to)
        return "ui/nothing"
    }

    private fun viewer(authentication: Authentication): Account = accountService.currentAccount(LoginIdentity.of(authentication))

    private companion object {
        /** Asks the page's Codeplug card to reload, as the transform chain changed (ADR-0032). */
        const val CHAIN_CHANGED = """{"recipe-chain-changed": {"target": "#codeplug-preview"}}"""
    }
}
