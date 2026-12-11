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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldMatch
import org.junit.jupiter.api.Test

class StableIdsTest {

    @Test
    fun `channel and talkgroup ids follow ADR-0014`() {
        StableIds.digitalChannel(42, 3100, Timeslot.TS1) shouldBe "ch-42-3100-ts1"
        StableIds.analogChannel(42) shouldBe "ch-42-fm"
        StableIds.simplexChannel(7) shouldBe "sx-7"
        StableIds.talkgroup("BrandMeister", 91) shouldBe "tg-brandmeister-91"
        StableIds.zone("Southern NH") shouldBe "zone-southern-nh"
    }

    @Test
    fun `slugs are plain ASCII words`() {
        StableIds.slug("  Québec / Montréal  ") shouldBe "quebec-montreal"
        StableIds.slug("***") shouldBe "x"
    }

    @Test
    fun `RX group list ids depend only on their talkgroups`() {
        val a = StableIds.rxGroupList(listOf("tg-bm-91", "tg-bm-3100"))
        a shouldBe StableIds.rxGroupList(listOf("tg-bm-3100", "tg-bm-91"))
        a shouldNotBe StableIds.rxGroupList(listOf("tg-bm-91"))
        a shouldMatch Regex("^rgl-[0-9a-f]{10}$")
    }
}
