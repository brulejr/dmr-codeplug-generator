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

package io.brulejr.recipe

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Step 2b: the contact cap is the smaller of the recipe's limit and the radio's (ADR-0025). */
class RecipeContactsTest {

    @Test
    fun `the cap is the smaller limit, and only the radio's limit counts as a cut by the device`() {
        RecipeContacts(limit = null).cap(50_000) shouldBe 50_000
        RecipeContacts(limit = null).cappedByDevice(50_000) shouldBe true
        RecipeContacts(limit = 1_000).cap(50_000) shouldBe 1_000
        RecipeContacts(limit = 1_000).cappedByDevice(50_000) shouldBe false
        RecipeContacts(limit = 60_000).cap(50_000) shouldBe 50_000
        RecipeContacts(limit = 60_000).cappedByDevice(50_000) shouldBe true
        RecipeContacts(limit = null).cap(null) shouldBe null
        RecipeContacts(limit = 7).cappedByDevice(null) shouldBe false
    }

    @Test
    fun `the filter reads one past the cap so a cut is noticed`() {
        val filter = RecipeContacts(countries = listOf("United States"), regions = listOf("Vermont"), limit = 10).filter(50_000)

        filter.limit shouldBe 11
        filter.countries shouldBe setOf("United States")
        filter.regions shouldBe setOf("Vermont")
        RecipeContacts().filter(null).limit shouldBe null
    }
}
