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
     * Shortens each name and keeps them unique, ignoring case (ADR-0043). A name clashes
     * only with earlier names sharing one of its [scopes] (by index; none given, or an empty
     * one, means a single scope for all). A clash first tries the name's tag from [tags]
     * (by index), `Parrot NH BrkMtn`, the name keeping at least its first letters and the
     * tag fitted to the rest of the length, unless an earlier name had the same name and tag.
     * A name still clashing, or without a tag, ends in `~2`, `~3`, ... within the length.
     */
    fun unique(
        names: List<String>,
        max: Int?,
        tags: List<String?> = emptyList(),
        scopes: List<Collection<String>> = emptyList(),
    ): List<String> {
        val taken = mutableMapOf<String, MutableSet<String>>()
        val nameTags = mutableSetOf<Pair<String, String>>()
        return names.mapIndexed { i, name ->
            val within = scopes.getOrNull(i)?.takeIf { it.isNotEmpty() } ?: listOf(EVERYWHERE)
            fun free(candidate: String) = within.none { candidate.lowercase() in taken[it].orEmpty() }
            val plain = shorten(name, max)
            // A tag tells a name apart only from names with another tag: the same name twice in one zone gets a number.
            val tag = tags.getOrNull(i)?.takeIf { nameTags.add(plain.lowercase() to it.trim().lowercase()) }
            val withTag = tag?.let { tagged(name, it, max) }
            val candidate = listOfNotNull(plain, withTag).firstOrNull(::free)
                ?: generateSequence(2) { it + 1 }
                    .map { n -> "~$n".let { suffix -> shorten(withTag ?: name, max?.let { it - suffix.length }) + suffix } }
                    .first(::free)
            within.forEach { taken.getOrPut(it) { mutableSetOf() }.add(candidate.lowercase()) }
            candidate
        }
    }

    /** `name tag` within [max]: the name cut to leave the tag [TAG] letters, the tag fitted to what is left. */
    private fun tagged(name: String, tag: String, max: Int?): String? {
        val text = tag.trim().replace(WHITESPACE, " ")
        if (text.isEmpty()) return null
        if (max == null) return "${shorten(name, null)} $text"
        if (max - 1 - TAG < NAME) return null
        val base = shorten(name, max - 1 - TAG)
        return "$base ${shorten(text, max - 1 - base.length)}"
    }

    private fun withoutVowels(word: String): String =
        if (word.length <= 1) word else word.first() + word.drop(1).filterNot { it in VOWELS }

    private val WHITESPACE = Regex("\\s+")
    private const val VOWELS = "aeiouAEIOU"
    private const val WORD = 3
    private const val TAG = 6
    private const val NAME = 3
    private const val EVERYWHERE = ""
}
