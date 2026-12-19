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

import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.report.Severity
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Pattern renames (ADR-0049), one `pattern => replacement` per line, run in order, each on the result of the one
 * before. Blank lines and lines starting with `#` are skipped. With limits (channel rules), a line may start with
 * `[DMR | FM] [zone pattern] ::`.
 */
class RenameRules private constructor(val rules: List<RenameRule>) {

    fun isEmpty(): Boolean = rules.isEmpty()

    /** Starts renaming, counting what each rule matches; [stage] and [noun] ("zone", "channel") are for the report. */
    fun start(report: ReportSink, stage: String, noun: String): Run = Run(report, stage, noun)

    inner class Run(private val report: ReportSink, private val stage: String, private val noun: String) {
        private val matched = IntArray(rules.size)

        /**
         * [name] with the rules that [applies] allows applied. Runs of spaces are collapsed and the name trimmed when a
         * rule changed it; a name the rules leave empty is kept as it was, with a warning.
         */
        fun rename(name: String, applies: (RenameRule) -> Boolean = { true }): String {
            var current = name
            rules.forEachIndexed { i, rule ->
                if (applies(rule) && rule.pattern.containsMatchIn(current)) {
                    matched[i]++
                    current = rule.pattern.replace(current, rule.replacement)
                }
            }
            if (current == name) return name
            val renamed = current.replace(SPACES, " ").trim()
            if (renamed.isEmpty()) {
                report.add(ReportEntry(Severity.WARN, stage, "RENAME_EMPTY", name, "the rules leave this $noun's name empty, so it keeps it"))
                return name
            }
            return renamed
        }

        /** One report entry per rule: how many names it matched, or a warning that it matched none. */
        fun finish() {
            rules.forEachIndexed { i, rule ->
                val subject = "line ${rule.line}: ${rule.text}"
                if (matched[i] == 0) {
                    report.add(ReportEntry(Severity.WARN, stage, "RENAME_UNUSED", subject, "matched no $noun"))
                } else {
                    val count = matched[i]
                    report.add(ReportEntry(Severity.INFO, stage, "RENAME_RULE", subject, "matched $count ${if (count == 1) noun else "${noun}s"}"))
                }
            }
        }
    }

    companion object {
        /** The most characters a field of rules holds. */
        const val MAX_LENGTH = 4000

        /** How many lines the field shows. */
        const val LINES = 6

        private val SPACES = Regex("\\s+")

        /**
         * Reads [text], with a mode and zone pattern before `::` when [limits] allows them.
         *
         * @throws IllegalArgumentException naming the first bad line, such as "line 2: has no =>"
         */
        fun parse(text: String?, limits: Boolean): RenameRules =
            RenameRules(text.orEmpty().lines().mapIndexedNotNull { i, raw -> rule(i + 1, raw.trim(), limits) })

        /** What is wrong with [text], or null when [parse] would read it. */
        fun problem(text: String?, limits: Boolean): String? = runCatching { parse(text, limits) }.exceptionOrNull()?.message

        private fun rule(line: Int, text: String, limits: Boolean): RenameRule? {
            if (text.isEmpty() || text.startsWith("#")) return null
            fun bad(message: String): Nothing = throw IllegalArgumentException("line $line: $message")
            val arrow = text.indexOf("=>").takeIf { it >= 0 } ?: bad("has no =>, as in pattern => replacement")
            var left = text.substring(0, arrow)
            val replacement = text.substring(arrow + 2).trim()
            var mode: RenameRule.Mode? = null
            var zones: Regex? = null
            val limit = left.indexOf("::")
            if (limit >= 0) {
                if (!limits) bad("only channel rules take limits before ::")
                val words = left.substring(0, limit).trim().split(SPACES, limit = 2).filter { it.isNotEmpty() }
                mode = words.firstOrNull()?.let { word -> RenameRule.Mode.entries.firstOrNull { it.name.equals(word, ignoreCase = true) } }
                val zonePattern = (if (mode == null) words else words.drop(1)).joinToString(" ").trim()
                if (zonePattern.isNotEmpty()) zones = compile(zonePattern) { bad("the zone pattern $it") }
                left = left.substring(limit + 2)
            }
            val pattern = left.trim().ifEmpty { bad("has no pattern before =>") }
            val regex = compile(pattern) { bad("the pattern $it") }
            replacementProblem(pattern, replacement)?.let { bad("the replacement $it") }
            return RenameRule(line, text, regex, replacement, mode, zones)
        }

        private fun compile(pattern: String, bad: (String) -> Nothing): Regex = try {
            Regex(pattern)
        } catch (e: PatternSyntaxException) {
            bad("does not compile: ${e.description}")
        }

        /**
         * Whether [replacement] fits [pattern]'s groups. The pattern is tried with an empty alternative, which always
         * matches, so the replacement is read against the pattern's groups whatever the name.
         */
        private fun replacementProblem(pattern: String, replacement: String): String? = try {
            Pattern.compile("(?:$pattern)|").matcher("").replaceFirst(replacement)
            null
        } catch (e: IllegalArgumentException) {
            "is not valid: ${e.message}"
        } catch (e: IndexOutOfBoundsException) {
            "refers to a group the pattern does not have (${e.message})"
        }
    }
}
