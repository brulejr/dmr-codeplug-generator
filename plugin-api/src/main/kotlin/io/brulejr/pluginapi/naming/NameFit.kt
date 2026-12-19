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

package io.brulejr.pluginapi.naming

/**
 * Shortens names to a device's length (ADR-0029): vowels after the first letter of each
 * word go first, from the last word back; then every word but the last is cut to three
 * letters, from the first on, leaving words with digits whole; then spaces go, from the
 * right; then the end is cut. The last word, usually what tells channels apart (the
 * talkgroup), is kept longest.
 */
object NameFit {

    fun shorten(name: String, max: Int?): String {
        val text = name.trim().replace(WHITESPACE, " ")
        if (max == null || text.length <= max) return text
        val words = text.split(' ').toMutableList()
        for (i in words.indices.reversed()) {
            words[i] = withoutVowels(words[i])
            if (words.joinToString(" ").length <= max) return words.joinToString(" ")
        }
        for (i in 0 until words.lastIndex) {
            if (words[i].length > WORD && words[i].none(Char::isDigit)) words[i] = words[i].take(WORD)
            if (words.joinToString(" ").length <= max) return words.joinToString(" ")
        }
        var joined = words.joinToString(" ")
        while (joined.length > max && joined.contains(' ')) {
            val space = joined.lastIndexOf(' ')
            joined = joined.removeRange(space, space + 1)
        }
        return joined.take(max).trimEnd()
    }

    /**
     * Shortens each name and keeps them unique, ignoring case: a name that clashes with an earlier one ends in `~2`,
     * `~3`, ... within the length. Used for zones, scan lists, RX group lists and talkgroups; channel names are the
     * recipe's to make unique (ADR-0052, which replaced ADR-0043's zone tags).
     */
    fun unique(names: List<String>, max: Int?): List<String> {
        val taken = mutableSetOf<String>()
        return names.map { name ->
            val plain = shorten(name, max)
            val candidate = plain.takeIf { it.lowercase() !in taken }
                ?: generateSequence(2) { it + 1 }
                    .map { n -> "~$n".let { suffix -> shorten(name, max?.let { it - suffix.length }) + suffix } }
                    .first { it.lowercase() !in taken }
            taken += candidate.lowercase()
            candidate
        }
    }

    private fun withoutVowels(word: String): String =
        if (word.length <= 1) word else word.first() + word.drop(1).filterNot { it in VOWELS }

    private val WHITESPACE = Regex("\\s+")
    private const val VOWELS = "aeiouAEIOU"
    private const val WORD = 3
}
