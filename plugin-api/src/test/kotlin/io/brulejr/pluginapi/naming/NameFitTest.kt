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

    @Test
    fun `a clash takes its tag first, fitted to the length, and the first of a name stays plain`() {
        val names = listOf("Parrot", "NE Regional", "Parrot", "NE Regional", "Parrot")
        val tags = listOf("NH Burke Mtn", "NH Burke Mtn", "VT Sampleton", "VT Sampleton", "VT Sampleton")
        // The same name and tag again, as in one zone, ends in a number.
        NameFit.unique(names, 16, tags) shouldContainExactly
            listOf("Parrot", "NE Regional", "Parrot VT Smpltn", "NE Rgnl VTSmpltn", "Parrot~2")
        // A name and tag that clash with another name end in a number too.
        NameFit.unique(listOf("Parrot VT Smpltn", "Parrot", "Parrot"), 16, listOf(null, null, "VT Sampleton")) shouldContainExactly
            listOf("Parrot VT Smpltn", "Parrot", "Prrt VT Smpltn~2")
    }

    @Test
    fun `a name without a tag, or with too little room for one, still ends in a number`() {
        NameFit.unique(listOf("Parrot", "Parrot"), 16, listOf("NH Burke Mtn", null)) shouldContainExactly listOf("Parrot", "Parrot~2")
        NameFit.unique(listOf("Parrot", "Parrot"), 8, listOf("NH Burke Mtn", "VT Sampleton")) shouldContainExactly listOf("Parrot", "Parrot~2")
        NameFit.unique(listOf("Parrot", "Parrot"), null, listOf(null, "VT Sampleton")) shouldContainExactly listOf("Parrot", "Parrot VT Sampleton")
    }

    @Test
    fun `names clash only within a shared scope`() {
        val scopes = listOf(setOf("zone-1"), setOf("zone-2"), setOf("zone-1", "zone-2"), setOf("zone-2"))
        NameFit.unique(listOf("Parrot", "Parrot", "Local", "LOCAL"), 10, scopes = scopes) shouldContainExactly
            listOf("Parrot", "Parrot", "Local", "LOCAL~2")
    }
}
