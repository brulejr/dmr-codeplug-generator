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

package io.brulejr.pluginapi.candidate

/**
 * Everything a recipe's selection chose, the input to expansion (ADR-0011). Private records
 * have already replaced the shared ones they match, and live sources are merged in.
 */
data class CandidateSet(
    val repeaters: List<CandidateRepeater> = emptyList(),
    val simplex: List<CandidateSimplex> = emptyList(),
    val talkgroups: List<CandidateTalkgroup> = emptyList(),
) {
    private val byId: Map<String, Candidate> = (repeaters + simplex).associateBy { it.id }

    init {
        require(byId.size == repeaters.size + simplex.size) { "candidate ids must be unique" }
        val talkgroupIds = talkgroups.map { it.id }.toSet()
        require(talkgroupIds.size == talkgroups.size) { "talkgroups must be unique by network and number" }
        val missing = repeaters.flatMap { r -> r.talkgroupPlan.map { it.talkgroupId } }.filterNot { it in talkgroupIds }.toSortedSet()
        require(missing.isEmpty()) { "talkgroup plans refer to unknown talkgroups $missing" }
    }

    fun candidate(id: String): Candidate? = byId[id]
}
