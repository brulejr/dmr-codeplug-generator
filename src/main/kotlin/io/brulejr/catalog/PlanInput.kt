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

package io.brulejr.catalog

/** One talkgroup on one timeslot of a plan the user edits. */
data class PlanInput(val timeslot: Int, val network: String, val number: Int, val name: String? = null) {
    /** What is wrong with this entry, by field; empty when it is fine. */
    fun errors(): Map<String, String> = buildMap {
        if (timeslot !in 1..2) put("timeslot", "must be 1 or 2")
        if (network.isBlank()) put("network", "is required")
        if (network.length > 100) put("network", "must be at most 100 characters")
        if (number !in 1..16_777_215) put("number", "must be a talkgroup number from 1 to 16777215")
        if ((name?.length ?: 0) > 200) put("name", "must be at most 200 characters")
    }

    /** The same talkgroup on the same timeslot, whatever its name. */
    fun sameSlot(other: PlanInput): Boolean =
        timeslot == other.timeslot && number == other.number && network.equals(other.network, ignoreCase = true)

    companion object {
        fun of(entry: PlanEntry) = PlanInput(entry.timeslot, entry.network, entry.number, entry.name)
    }
}
