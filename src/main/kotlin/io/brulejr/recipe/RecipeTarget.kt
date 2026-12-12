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
 * One of a recipe's targets: a target plugin and one of its device profiles (ADR-0028).
 *
 * @property value both as one value, `target-qdmr/dm32uv`, as forms and the API give it
 */
data class RecipeTarget(val targetPluginId: String, val deviceProfileId: String) {
    val value: String get() = "$targetPluginId/$deviceProfileId"

    companion object {
        /** Splits a `plugin/profile` value; null when it has no profile. */
        fun parse(value: String): RecipeTarget? {
            val plugin = value.substringBefore('/', "").trim()
            val profile = value.substringAfter('/', "").trim()
            return if (plugin.isEmpty() || profile.isEmpty()) null else RecipeTarget(plugin, profile)
        }
    }
}
