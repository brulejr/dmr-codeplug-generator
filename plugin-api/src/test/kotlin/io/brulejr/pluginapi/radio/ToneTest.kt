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

package io.brulejr.pluginapi.radio

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ToneTest {

    @Test
    fun `text codes round-trip`() {
        Tone.Ctcss(1000).text shouldBe "C1000"
        Tone.Ctcss(670).text shouldBe "C670"
        Tone.Dcs(23).text shouldBe "D023N"
        Tone.Dcs(754, inverted = true).text shouldBe "D754I"
        listOf("C1000", "C670", "C2541", "D023N", "D754I").forEach { Tone.parse(it).text shouldBe it }
    }

    @Test
    fun `parse gives the typed tone`() {
        Tone.parse("C1318") shouldBe Tone.Ctcss(1318)
        Tone.parse("D023I") shouldBe Tone.Dcs(23, inverted = true)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "100.0", "C", "C99", "C3000", "D23N", "D089N", "D023X", "d023n", "C1000 "])
    fun `rejects anything else`(text: String) {
        shouldThrow<IllegalArgumentException> { Tone.parse(text) }
    }

    @Test
    fun `DCS codes are octal`() {
        shouldThrow<IllegalArgumentException> { Tone.Dcs(28) }
        shouldThrow<IllegalArgumentException> { Tone.Dcs(0) }
        shouldThrow<IllegalArgumentException> { Tone.Ctcss(2600) }
    }
}
