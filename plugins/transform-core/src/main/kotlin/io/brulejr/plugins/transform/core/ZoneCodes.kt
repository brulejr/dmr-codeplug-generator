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

import io.brulejr.pluginapi.ir.Zone

/**
 * Zone codes for the Channels transform's zone suffix (ADR-0052): at most [LENGTH] letters and digits from a zone's
 * name, typically a state's 2 and a place's 3, such as `VTBRK` for `VT Burke`, unique ignoring case. Codes pinned by hand are taken first, then each zone
 * whose first choice no other zone shares keeps it, then zones sharing a first choice take their first free choice
 * in zone-id order, so a new zone changes only the codes of zones that collide with it.
 */
object ZoneCodes {
    /** The longest code. */
    const val LENGTH = 5

    /** The most characters the pinned codes' field holds. */
    const val MAX_LENGTH = 4000

    /** How many lines the pinned codes' field shows. */
    const val LINES = 8

    /** A code pinned by hand on [line]: `zone name => CODE`, [code] uppercased. */
    data class Pin(val line: Int, val zone: String, val code: String)

    /** A zone's [code], and [pin] when it was pinned. */
    data class Code(val zone: Zone, val code: String, val firstChoice: String, val pin: Pin?)

    /** Codes by zone id; [codes] in zone order; the pins no zone took. */
    class Assignment(val codes: List<Code>, val unusedPins: List<Pin>) {
        private val byZone = codes.associateBy { it.zone.id }

        fun of(zoneId: String): String? = byZone[zoneId]?.code
    }

    /**
     * Reads `zone name => CODE` lines; blank lines and lines starting with `#` are skipped.
     *
     * @throws IllegalArgumentException naming the first bad line, such as "line 2: has no =>"
     */
    fun parse(text: String?): List<Pin> {
        val pins = mutableListOf<Pin>()
        text.orEmpty().lines().forEachIndexed { i, raw ->
            val line = i + 1
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed
            fun bad(message: String): Nothing = throw IllegalArgumentException("line $line: $message")
            val arrow = trimmed.indexOf("=>").takeIf { it >= 0 } ?: bad("has no =>, as in zone name => CODE")
            val zone = trimmed.substring(0, arrow).trim().ifEmpty { bad("has no zone name before =>") }
            val code = trimmed.substring(arrow + 2).trim().uppercase()
            if (!CODE.matches(code)) bad("the code \"$code\" is not 1 to $LENGTH letters and digits")
            pins.firstOrNull { it.zone.equals(zone, ignoreCase = true) }?.let { bad("zone \"$zone\" is pinned on line ${it.line} too") }
            pins.firstOrNull { it.code == code }?.let { bad("code \"$code\" is pinned on line ${it.line} too") }
            pins += Pin(line, zone, code)
        }
        return pins
    }

    /** What is wrong with [text], or null when [parse] would read it. */
    fun problem(text: String?): String? = runCatching { parse(text) }.exceptionOrNull()?.message

    /** A code for each of [zones], [pins] first. */
    fun assign(zones: List<Zone>, pins: List<Pin>): Assignment {
        val byId = zones.sortedBy { it.id }
        val chosen = mutableMapOf<String, Code>()
        val taken = mutableSetOf<String>()
        val unused = mutableListOf<Pin>()
        val choices = zones.associate { it.id to candidates(it.name) }
        pins.forEach { pin ->
            val zone = byId.firstOrNull { it.name.equals(pin.zone, ignoreCase = true) && it.id !in chosen }
            if (zone == null) {
                unused += pin
            } else {
                chosen[zone.id] = Code(zone, pin.code, choices.getValue(zone.id).first(), pin)
                taken += pin.code
            }
        }
        val rest = byId.filter { it.id !in chosen }
        val firsts = rest.groupingBy { choices.getValue(it.id).first() }.eachCount()
        rest.forEach { zone ->
            val first = choices.getValue(zone.id).first()
            if (firsts[first] == 1 && first !in taken) {
                chosen[zone.id] = Code(zone, first, first, null)
                taken += first
            }
        }
        rest.filter { it.id !in chosen }.forEach { zone ->
            val all = choices.getValue(zone.id)
            val code = all.firstOrNull { it !in taken } ?: error("no free code for zone ${zone.name}")
            chosen[zone.id] = Code(zone, code, all.first(), null)
            taken += code
        }
        return Assignment(zones.map { chosen.getValue(it.id) }, unused)
    }

    /**
     * [name]'s codes in order of preference: the first choice, the same pattern with later letters, then the first
     * choice cut by one letter for a digit, by two for two digits, by three for three digits.
     */
    fun candidates(name: String): List<String> {
        val words = words(name).take(LENGTH)
        val slots = IntArray(words.size) { 1 }
        // A short all-capitals word, such as a state, is kept whole when the code has room for it.
        words.forEachIndexed { i, word -> if (word.whole && slots.sum() - 1 + word.text.length <= LENGTH) slots[i] = word.text.length }
        // Room left goes to each word's next letters, longest word first, taking turns.
        val order = words.indices.sortedWith(compareByDescending<Int> { words[it].text.length }.thenBy { it })
        var room = LENGTH - slots.sum()
        while (room > 0 && order.any { slots[it] < words[it].text.length }) {
            for (i in order) {
                if (room == 0) break
                if (slots[i] < words[i].text.length) {
                    slots[i]++
                    room--
                }
            }
        }
        // Each word's choices: its letters whole, or its first letter and a combination of its later letters.
        val options: List<List<String>> = words.mapIndexed { i, word ->
            if (word.whole && slots[i] == word.text.length) {
                listOf(word.text)
            } else {
                combinations(word.extras.size, slots[i] - 1).map { picks ->
                    (listOf(0) + picks.map { word.extras[it] }).sorted().map { word.text[it] }.joinToString("")
                }
            }
        }
        val patterns = mutableListOf<String>()
        fun product(i: Int, prefix: String) {
            if (patterns.size >= PATTERNS) return
            if (i == options.size) {
                patterns += prefix
                return
            }
            options[i].forEach { product(i + 1, prefix + it) }
        }
        product(0, "")
        val first = patterns.first()
        val numbered = (2..9).map { first.take(LENGTH - 1) + it } + (10..99).map { first.take(LENGTH - 2) + it } +
            (100..999).map { first.take(LENGTH - 3) + it }
        return (patterns + numbered).distinct()
    }

    /** A word of a zone name, uppercased; [whole] for 2 or 3 capitals, such as a state. */
    private class Word(source: String) {
        val text = source.uppercase()
        val whole = source.length in 2..3 && source.all { it in 'A'..'Z' }

        /** Positions after the first, consonants and digits before vowels. */
        val extras: List<Int> = (1 until text.length).sortedBy { if (text[it] in VOWELS) 1 else 0 }
    }

    private fun words(name: String): List<Word> =
        name.split(SEPARATORS).filter { it.isNotEmpty() }.flatMap { it.split(BOUNDARIES) }.filter { it.isNotEmpty() }
            .map(::Word).ifEmpty { listOf(Word("Zone")) }

    /** Every [k] of `0 until n` in increasing order, the lowest first. */
    private fun combinations(n: Int, k: Int): List<List<Int>> {
        if (k == 0) return listOf(emptyList())
        if (k > n) return emptyList()
        val out = mutableListOf<List<Int>>()
        fun walk(start: Int, picked: List<Int>) {
            if (out.size >= PATTERNS) return
            if (picked.size == k) {
                out += picked
                return
            }
            for (i in start until n) walk(i + 1, picked + i)
        }
        walk(0, emptyList())
        return out
    }

    private val CODE = Regex("^[A-Z0-9]{1,$LENGTH}$")
    private val SEPARATORS = Regex("[^A-Za-z0-9]+")
    private val BOUNDARIES = Regex("(?<=[a-z])(?=[A-Z])|(?<=[A-Za-z])(?=[0-9])|(?<=[0-9])(?=[A-Za-z])")
    private const val VOWELS = "AEIOU"
    private const val PATTERNS = 200
}
