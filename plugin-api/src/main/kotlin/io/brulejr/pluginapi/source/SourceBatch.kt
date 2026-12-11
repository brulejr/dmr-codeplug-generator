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

package io.brulejr.pluginapi.source

/** Everything one run of a source produced. Assignments refer to repeaters in the same batch. */
data class SourceBatch(
    val repeaters: List<SourceRepeater> = emptyList(),
    val simplex: List<SourceSimplex> = emptyList(),
    val talkgroups: List<SourceTalkgroup> = emptyList(),
    val assignments: List<SourceTalkgroupAssignment> = emptyList(),
) {
    init {
        val keys = repeaters.map { it.nativeKey }
        require(keys.size == keys.toSet().size) { "repeater native keys must be unique within a batch" }
        val simplexKeys = simplex.map { it.nativeKey }
        require(simplexKeys.size == simplexKeys.toSet().size) { "simplex native keys must be unique within a batch" }
        val unknown = assignments.map { it.repeaterNativeKey }.filterNot { it in keys.toSet() }.toSortedSet()
        require(unknown.isEmpty()) { "talkgroup assignments refer to repeaters not in the batch: $unknown" }
    }
}
