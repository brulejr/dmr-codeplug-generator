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
 * Whole-word replacements such as `Wide=Wd, Local=Lcl`, matched ignoring case and applied in the order
 * given. An empty replacement removes the word.
 */
class Abbreviations(text: String?) {
    private val rules: List<Pair<Regex, String>> = text.orEmpty().split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { rule ->
            val (word, short) = rule.split('=', limit = 2).map { it.trim() }
            Regex("(?<![\\p{L}\\p{N}])${Regex.escape(word)}(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE) to short
        }

    fun apply(name: String): String =
        rules.fold(name) { acc, (word, short) -> word.replace(acc, Regex.escapeReplacement(short)) }
            .replace(SPACES, " ").trim()

    companion object {
        /** A comma-separated list of `word=short` pairs; the word may not be empty. */
        const val PATTERN = "^\\s*[^=,]*[^=,\\s][^=,]*=[^=,]*(,\\s*[^=,]*[^=,\\s][^=,]*=[^=,]*)*\\s*,?\\s*$"

        private val SPACES = Regex("\\s+")
    }
}
