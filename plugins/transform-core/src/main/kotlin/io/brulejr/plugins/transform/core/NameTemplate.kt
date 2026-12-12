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

package io.brulejr.plugins.transform.core

/**
 * A channel-name template such as `{city} {tg}`: placeholders in braces, anything else kept as written. An
 * unknown placeholder never reaches here, because [PATTERN] refuses it when the recipe is saved.
 */
class NameTemplate(private val template: String) {
    /** Fills the placeholders, then collapses runs of spaces left by empty values. */
    fun render(values: Map<String, String>): String =
        PLACEHOLDER.replace(template) { values[it.groupValues[1]].orEmpty() }.replace(SPACES, " ").trim()

    companion object {
        val PLACEHOLDERS = listOf("name", "city", "callsign", "tg", "tgnum", "ts", "band", "mode")

        /** A template made only of plain text and known placeholders. */
        val PATTERN = "^([^{}]|\\{(${PLACEHOLDERS.joinToString("|")})\\})*$"

        private val PLACEHOLDER = Regex("\\{([a-z]+)\\}")
        private val SPACES = Regex("\\s+")
    }
}
