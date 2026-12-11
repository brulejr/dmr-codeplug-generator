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

import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class CandidateSetTest {

    private val talkgroup = CandidateTalkgroup("BrandMeister", 3100, "USA")
    private val repeater = CandidateRepeater(
        poolId = 1, callsign = "N0CALL", name = "Somewhere", rxHz = 446_500_000, txHz = 441_500_000,
        mode = RepeaterMode.DMR, colorCode = 1, city = "Somewhere",
        talkgroupPlan = listOf(TalkgroupPlanEntry(talkgroup.id, Timeslot.TS1)),
    )
    private val simplex = CandidateSimplex(poolId = 1, name = "Simplex 1", freqHz = 446_075_000, mode = SimplexMode.FM)

    @Test
    fun `candidates are found by id`() {
        val set = CandidateSet(listOf(repeater), listOf(simplex), listOf(talkgroup))
        set.candidate("repeater-1") shouldBe repeater
        set.candidate("simplex-1") shouldBe simplex
        set.candidate("repeater-2") shouldBe null
    }

    @Test
    fun `talkgroup plans must refer to known talkgroups`() {
        shouldThrow<IllegalArgumentException> { CandidateSet(listOf(repeater)) }
            .message shouldContain "tg-brandmeister-3100"
    }

    @Test
    fun `DMR candidates need a color code`() {
        shouldThrow<IllegalArgumentException> { repeater.copy(colorCode = null) }
        repeater.copy(mode = RepeaterMode.FM, colorCode = null)
    }
}
