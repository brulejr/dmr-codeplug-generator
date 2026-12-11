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

package io.brulejr.pluginapi

import io.brulejr.pluginapi.radio.Timeslot
import java.security.MessageDigest
import java.text.Normalizer

/**
 * Ids for candidates and IR elements, built from data that does not change between runs, so
 * the same input gives the same ids and a small data change a small codeplug diff (ADR-0014).
 */
object StableIds {
    fun repeaterCandidate(poolId: Long): String = "repeater-$poolId"

    fun simplexCandidate(poolId: Long): String = "simplex-$poolId"

    fun digitalChannel(repeaterPoolId: Long, talkgroupNumber: Int, timeslot: Timeslot): String =
        "ch-$repeaterPoolId-$talkgroupNumber-${timeslot.name.lowercase()}"

    fun analogChannel(repeaterPoolId: Long): String = "ch-$repeaterPoolId-fm"

    fun simplexChannel(simplexPoolId: Long): String = "sx-$simplexPoolId"

    fun talkgroup(network: String, number: Int): String = "tg-${slug(network)}-$number"

    fun zone(name: String): String = "zone-${slug(name)}"

    fun scanList(name: String): String = "scan-${slug(name)}"

    /** Named by its content, so lists with the same talkgroups share an id (ADR-0013). */
    fun rxGroupList(talkgroupIds: Collection<String>): String = "rgl-${shortHash(talkgroupIds.sorted().joinToString(","))}"

    /** Lower case ASCII letters and digits joined by single hyphens; accents are dropped. */
    fun slug(text: String): String {
        val ascii = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "")
        return ascii.lowercase().replace(NON_ALNUM, "-").trim('-').ifEmpty { "x" }
    }

    private fun shortHash(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(5).joinToString("") { "%02x".format(it) }

    private val MARKS = Regex("\\p{M}+")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
}
