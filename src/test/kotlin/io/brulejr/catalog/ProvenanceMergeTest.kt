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

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

/** Step 1b: which source's values a pool row takes, and what counts as a conflict (PLAN.md §6.2). */
class ProvenanceMergeTest {

    private val t0 = Instant.parse("2026-12-01T00:00:00Z")

    private fun record(source: String, priority: Int, seen: Instant = t0, retired: Boolean = false, fields: RepeaterFields) =
        Provenance(source.hashCode().toLong(), source, priority, "k", seen, if (retired) seen else null, fields)

    private val base = RepeaterFields("N0CALL", "Hilltop", 442_100_000, 447_100_000, "DMR", colorCode = 1)

    @Test
    fun `higher priority first, then the most recently seen, retired records last`() {
        val records = listOf(
            record("old", 5, fields = base),
            record("new", 5, seen = t0.plusSeconds(60), fields = base),
            record("top", 9, retired = true, fields = base),
            record("low", 1, fields = base),
        )
        precedence(records).map { it.sourceName } shouldContainExactly listOf("new", "old", "low")
    }

    @Test
    fun `when every record is retired, they still give the row its values`() {
        precedence(listOf(record("a", 1, retired = true, fields = base))).map { it.sourceName } shouldContainExactly listOf("a")
    }

    @Test
    fun `merge fills each field from the best record that has it, the position as a whole`() {
        val merged = RepeaterFields.merge(
            listOf(
                base.copy(name = "Best", city = null, lat = 42.0, lon = null),
                base.copy(name = "Second", city = "Testville", lat = 43.0, lon = -71.0, network = "TGIF"),
            ),
        )
        merged.name shouldBe "Best"
        merged.city shouldBe "Testville"
        (merged.lat to merged.lon) shouldBe (43.0 to -71.0)
        merged.network shouldBe "TGIF"
    }

    @Test
    fun `a conflict is two active records giving different values, and a missing value is none`() {
        val records = listOf(
            record("A", 2, fields = base.copy(name = "One", city = "Testville")),
            record("B", 1, fields = base.copy(name = "Two", city = null)),
            record("C", 3, retired = true, fields = base.copy(name = "Three")),
        )
        val conflicts = conflicts(records, RepeaterFields.COMPARED)
        conflicts.map { it.field } shouldContainExactly listOf("name")
        conflicts.single().describe() shouldBe "name differs: 'One' from A; 'Two' from B"
        conflicts(records.take(1), RepeaterFields.COMPARED).shouldBeEmpty()
    }

    @Test
    fun `frequencies show at least three decimals`() {
        formatMhz(442_100_000) shouldBe "442.100"
        formatMhz(445_112_500) shouldBe "445.1125"
        formatMhz(146_520_000) shouldBe "146.520"
    }
}
