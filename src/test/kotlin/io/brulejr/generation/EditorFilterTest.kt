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
package io.brulejr.generation

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Step 16a: the editor grid's filters as requests carry them (ADR-0051). */
class EditorFilterTest {

    @Test
    fun `the filters are read trimmed, and the Show menu's old hidden is the hidden status`() {
        EditorFilter.of(mapOf("zone" to " zone-vt ", "q" to "  burke ", "mode" to "FM", "status" to "Edited", "layer" to "common")) shouldBe
            EditorFilter(zone = "zone-vt", q = "burke", mode = "fm", status = "edited")
        EditorFilter.of(mapOf("zone" to "hidden", "status" to "added")) shouldBe EditorFilter(status = "hidden")
        EditorFilter.of(mapOf("q" to "x".repeat(150))).q.length shouldBe EditorFilter.MAX_QUERY
    }

    @Test
    fun `requests always carry the Show menu, the address only what is set`() {
        val filter = EditorFilter(q = "a b&c", region = "VT")
        filter.query() shouldBe "zone=&q=a+b%26c&region=VT"
        filter.address() shouldBe "q=a+b%26c&region=VT"
        EditorFilter().address() shouldBe ""
        EditorFilter(zone = "zone-vt").narrowed shouldBe false
        EditorFilter(zone = "zone-vt").any shouldBe true
        EditorFilter(zone = "zone-vt", band = "UHF").withoutZone() shouldBe EditorFilter(band = "UHF")
    }
}
