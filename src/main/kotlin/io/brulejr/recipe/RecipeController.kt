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
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/** A user's recipes. Bodies are [RecipeForm]: absent checkboxes are false, as in the form. */
@RestController
@RequestMapping("/api/recipes")
class RecipeController(
    private val recipeService: RecipeService,
    private val accountService: AccountService,
) {

    @GetMapping
    fun recipes(authentication: Authentication): List<Recipe> = recipeService.recipes(viewer(authentication))

    /** The target and device profile values a recipe's `target` can take. */
    @GetMapping("/targets")
    fun targets(): List<TargetChoice> = recipeService.targets()

    @PostMapping
    fun create(authentication: Authentication, @RequestBody form: RecipeForm): ResponseEntity<Any> = saved(recipeService.create(viewer(authentication), form), HttpStatus.CREATED)

    @GetMapping("/{id}")
    fun recipe(authentication: Authentication, @PathVariable id: Long): Recipe = recipeService.recipe(viewer(authentication), id)

    @PutMapping("/{id}")
    fun update(authentication: Authentication, @PathVariable id: Long, @RequestBody form: RecipeForm): ResponseEntity<Any> =
        saved(recipeService.update(viewer(authentication), id, form), HttpStatus.OK)

    /** Replaces the recipe's transform chain; each step's parameters are checked against its plugin. */
    @PutMapping("/{id}/transforms")
    fun saveTransforms(authentication: Authentication, @PathVariable id: Long, @RequestBody steps: List<TransformStep>): ResponseEntity<Any> =
        saved(recipeService.saveTransforms(viewer(authentication), id, steps), HttpStatus.OK)

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(authentication: Authentication, @PathVariable id: Long) = recipeService.delete(viewer(authentication), id)

    /** What the recipe selects from the pool now. */
    @GetMapping("/{id}/preview")
    fun preview(authentication: Authentication, @PathVariable id: Long): RecipePreview {
        val viewer = viewer(authentication)
        return recipeService.preview(viewer, recipeService.recipe(viewer, id))
    }

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(): ResponseEntity<Any> = ResponseEntity.notFound().build()

    private fun saved(result: RecipeResult, status: HttpStatus): ResponseEntity<Any> =
        if (result.recipe != null) ResponseEntity.status(status).body(result.recipe)
        else ResponseEntity.badRequest().body(mapOf("errors" to result.errors))

    private fun viewer(authentication: Authentication): Account = accountService.currentAccount(LoginIdentity.of(authentication))
}
