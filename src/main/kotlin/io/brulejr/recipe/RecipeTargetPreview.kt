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

/**
 * One of a recipe's targets as its page shows it.
 *
 * @property label the target and device profile's names; the value when it is not loaded
 * @property loaded whether the target plugin and its device profile are loaded now
 * @property contactCap how many contacts this radio gets at most; null with contacts off or no limit
 * @property contactsCappedByDevice whether the radio's maximum, not the recipe's, sets [contactCap]
 */
data class RecipeTargetPreview(
    val value: String,
    val label: String,
    val loaded: Boolean,
    /** Whether its plugin is on; an off target cannot be generated (ADR-0037). */
    val on: Boolean = true,
    val contactCap: Int?,
    val contactsCappedByDevice: Boolean,
)
