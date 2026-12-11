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

import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.Timeslot
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class SourceBatchTest {

    private val repeater = SourceRepeater(
        nativeKey = "N0CALL-446.5", callsign = "N0CALL", name = "Somewhere",
        rxHz = 446_500_000, txHz = 441_500_000, mode = RepeaterMode.DMR, colorCode = 1, country = "US",
    )

    @Test
    fun `assignments must refer to repeaters in the batch`() {
        SourceBatch(listOf(repeater), assignments = listOf(SourceTalkgroupAssignment("N0CALL-446.5", "BrandMeister", 3100, Timeslot.TS1)))
        shouldThrow<IllegalArgumentException> {
            SourceBatch(listOf(repeater), assignments = listOf(SourceTalkgroupAssignment("other", "BrandMeister", 3100, Timeslot.TS1)))
        }.message shouldContain "[other]"
    }

    @Test
    fun `native keys are unique and records check their values`() {
        shouldThrow<IllegalArgumentException> { SourceBatch(listOf(repeater, repeater)) }
        shouldThrow<IllegalArgumentException> { repeater.copy(country = "USA") }
        shouldThrow<IllegalArgumentException> { repeater.copy(colorCode = null) }
    }
}
