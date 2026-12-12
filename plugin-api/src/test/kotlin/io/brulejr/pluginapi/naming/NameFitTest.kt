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

package io.brulejr.pluginapi.naming

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class NameFitTest {

    @Test
    fun `a name that fits is only tidied`() {
        NameFit.shorten("  Hill   Top ", 16) shouldBe "Hill Top"
        NameFit.shorten("Sampleton Hilltop Repeater", null) shouldBe "Sampleton Hilltop Repeater"
    }

    @Test
    fun `vowels go first, then leading words are cut to three letters, then spaces, then the end`() {
        NameFit.shorten("Burke Mountain Local", 14) shouldBe "Burke Mntn Lcl"
        NameFit.shorten("Burke Mountain Local", 12) shouldBe "Brk Mntn Lcl"
        NameFit.shorten("Burke Mountain Local", 11) shouldBe "Brk Mnt Lcl"
        NameFit.shorten("Burke Mountain Local", 10) shouldBe "Brk MntLcl"
        NameFit.shorten("Burke Mountain Local", 6) shouldBe "BrkMnt"
        NameFit.shorten("TG 3100 Ext", 7) shouldBe "TG3100E"
        // The last word, which tells channels apart, survives the longest.
        NameFit.shorten("Sampleton Hilltop Made Up Talkgroup 12", 16) shouldBe "Smp HllMdUpTlk12"
    }

    @Test
    fun `unique names end in a number within the length, ignoring case`() {
        NameFit.unique(listOf("Sampleton North", "Sampleton South", "sampleton nrth", "Other"), 8) shouldContainExactly
            listOf("Smp Nrth", "Smp Sth", "smpnrt~2", "Other")
        NameFit.unique(listOf("Same", "Same", "Same"), null) shouldContainExactly listOf("Same", "Same~2", "Same~3")
    }
}
