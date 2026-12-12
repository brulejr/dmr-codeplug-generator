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

import io.brulejr.pluginapi.radio.Tone
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PoolEditValuesTest {

    @Test
    fun `values are read as people type them and stored in one form`() {
        normalizeField("callsign", " n0call ") shouldBe "N0CALL"
        normalizeField("callsign", "") shouldBe null
        normalizeField("colorCode", "7") shouldBe "7"
        normalizeField("country", "us") shouldBe "US"
        normalizeField("status", "off air") shouldBe "OFF_AIR"
        normalizeField("lat", "44.5") shouldBe "44.5"
        normalizeField("txTone", "110.9") shouldBe "C1109"
        normalizeField("txTone", "  ") shouldBe null
    }

    @Test
    fun `bad values are refused with a message`() {
        shouldThrow<IllegalArgumentException> { normalizeField("name", " ") }.message shouldBe "is required"
        shouldThrow<IllegalArgumentException> { normalizeField("callsign", "NODIGIT") }.message shouldBe
            "must be 3 to 10 letters and digits, with a digit"
        shouldThrow<IllegalArgumentException> { normalizeField("colorCode", "16") }.message shouldBe "must be a number from 0 to 15"
        shouldThrow<IllegalArgumentException> { normalizeField("lat", "91") }.message shouldBe "must be a number from -90 to 90"
        shouldThrow<IllegalArgumentException> { normalizeField("country", "Atlantis") }.message shouldBe "must be a country code or name, such as US or United States"
        normalizeField("country", "USA") shouldBe "US"
        shouldThrow<IllegalArgumentException> { normalizeField("status", "busy") }
        shouldThrow<IllegalArgumentException> { normalizeField("txTone", "nonsense") }.message shouldBe "must be a tone such as 110.9 or D023N"
        shouldThrow<IllegalArgumentException> { normalizeField("txTone", "300.0") }.message shouldBe "CTCSS tone 300.0 Hz is outside 67.0 to 254.1 Hz"
        shouldThrow<IllegalArgumentException> { normalizeField("frequency", "1") }
    }

    @Test
    fun `tones take the common written forms`() {
        parseToneInput("110.9") shouldBe Tone.Ctcss(1109)
        parseToneInput("100") shouldBe Tone.Ctcss(1000)
        parseToneInput("C1109") shouldBe Tone.Ctcss(1109)
        parseToneInput("110.9 Hz") shouldBe Tone.Ctcss(1109)
        parseToneInput("023") shouldBe Tone.Dcs(23)
        parseToneInput("d023") shouldBe Tone.Dcs(23)
        parseToneInput("D023I") shouldBe Tone.Dcs(23, inverted = true)
        parseToneInput("343N") shouldBe Tone.Dcs(343)
        toneLabel("C1109") shouldBe "110.9"
        toneLabel("C1000") shouldBe "100.0"
        toneLabel("D023N") shouldBe "D023N"
        toneLabel(null) shouldBe null
    }

    @Test
    fun `megahertz become hertz exactly`() {
        parseMhz("448.575") shouldBe 448_575_000L
        parseMhz(" 146.52 ") shouldBe 146_520_000L
        shouldThrow<IllegalArgumentException> { parseMhz("") }.message shouldBe "is required"
        shouldThrow<IllegalArgumentException> { parseMhz("abc") }.message shouldBe "must be in MHz, such as 448.575"
        shouldThrow<IllegalArgumentException> { parseMhz("0.5") }.message shouldBe "must be from 1 to 10000 MHz"
        shouldThrow<IllegalArgumentException> { parseMhz("448.5755555") }.message shouldBe "must be a whole number of hertz"
    }

    @Test
    fun `edits lay over values, and a null edit clears a field`() {
        val merged = RepeaterFields("N0CALL", "Hilltop", 448_575_000, 443_575_000, "DMR", colorCode = 1, city = "Sampleton")
        val edited = merged.withEdits(mapOf("callsign" to "N1CALL", "city" to null, "colorCode" to "5"))
        edited.callsign shouldBe "N1CALL"
        edited.city shouldBe null
        edited.colorCode shouldBe 5
        edited.name shouldBe "Hilltop"
        merged.withEdits(emptyMap()) shouldBe merged
    }

    @Test
    fun `only fields changed from what the form showed count as changes`() {
        changedFields(
            submitted = mapOf("callsign" to "N1CALL", "name" to "Hilltop ", "city" to ""),
            shown = mapOf("callsign" to "", "name" to "Hilltop", "city" to "Sampleton"),
        ) shouldBe mapOf("callsign" to "N1CALL", "city" to "")
    }
}
