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

package io.brulejr.plugins.source.nedecn

/**
 * The rules of a site's `robots.txt` for one user agent: the group naming the agent, or the
 * `*` group when none does. The longest matching rule decides, `Allow` winning a tie; `*`
 * matches any run of characters and a final `$` the end of the path.
 */
class RobotsTxt private constructor(private val rules: List<Rule>) {

    private data class Rule(val allow: Boolean, val path: String) {
        private val regex = Regex(
            "^" + path.removeSuffix("$").split('*').joinToString(".*") { Regex.escape(it) } + if (path.endsWith('$')) "$" else "",
        )

        fun matches(target: String) = regex.containsMatchIn(target)
    }

    /** Whether the agent may fetch [path]. */
    fun allows(path: String): Boolean {
        val best = rules.filter { it.matches(path) }.maxWithOrNull(compareBy<Rule>({ it.path.length }, { it.allow })) ?: return true
        return best.allow
    }

    companion object {
        /** No rules at all, as when the site has no `robots.txt`. */
        val NONE = RobotsTxt(emptyList())

        /** The rules in [text] for the agent whose product token is [agent]. */
        fun parse(text: String, agent: String): RobotsTxt {
            val groups = mutableListOf<Pair<List<String>, MutableList<Rule>>>()
            var agents = mutableListOf<String>()
            var rules = mutableListOf<Rule>()
            var inRules = false
            for (raw in text.lineSequence()) {
                val line = raw.substringBefore('#').trim()
                val field = line.substringBefore(':', "").trim().lowercase()
                val value = line.substringAfter(':', "").trim()
                when (field) {
                    "user-agent" -> {
                        if (inRules) {
                            groups += agents to rules
                            agents = mutableListOf()
                            rules = mutableListOf()
                            inRules = false
                        }
                        agents += value.lowercase()
                    }
                    "allow", "disallow" -> {
                        inRules = true
                        // An empty Disallow allows everything, which no rule says as well.
                        if (value.isNotEmpty()) rules += Rule(field == "allow", value)
                    }
                }
            }
            if (agents.isNotEmpty()) groups += agents to rules
            val token = agent.lowercase()
            val named = groups.filter { (names, _) -> names.any { it != "*" && token.startsWith(it) } }
            val chosen = named.ifEmpty { groups.filter { (names, _) -> "*" in names } }
            return RobotsTxt(chosen.flatMap { it.second })
        }
    }
}
