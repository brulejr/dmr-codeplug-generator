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

package io.brulejr.pluginapi.place

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Step 3a: countries, regions and networks normalized (ADR-0027). */
class PlacesTest {

    @Test
    fun `countries become ISO alpha-2 from codes and English names`() {
        listOf("US", "us", "USA", "United States", "united states of america", " U.S.A. ").forEach { Places.country(it) shouldBe "US" }
        Places.country("Canada") shouldBe "CA"
        Places.country("CAN") shouldBe "CA"
        Places.country("Germany") shouldBe "DE"
        Places.country("United Kingdom") shouldBe "GB"
        Places.country("Atlantis") shouldBe "Atlantis"
        Places.country("  ") shouldBe null
        Places.country(null) shouldBe null
        Places.isCountryCode("United States") shouldBe true
        Places.isCountryCode("Atlantis") shouldBe false
    }

    @Test
    fun `US and Canadian regions become ISO 3166-2 from postal codes, names and ISO codes`() {
        listOf("VT", "vt", "Vermont", " VERMONT ", "US-VT", "us-vt").forEach { Places.region(it, "US") shouldBe "US-VT" }
        Places.region("Vermont", "United States") shouldBe "US-VT"
        Places.region("New Hampshire", null) shouldBe "US-NH"
        Places.region("Québec", "CA") shouldBe "CA-QC"
        Places.region("Quebec") shouldBe "CA-QC"
        Places.region("ON", "Canada") shouldBe "CA-ON"
        Places.region("Washington D.C.", "US") shouldBe "US-DC"
        Places.region("CA", "US") shouldBe "US-CA"
        Places.region("ON", "US") shouldBe "ON"
        Places.region("Bavaria", "DE") shouldBe "Bavaria"
        Places.region("Somewhere", null) shouldBe "Somewhere"
        Places.region("", "US") shouldBe null
    }

    @Test
    fun `regions are shown short, and known ones have a name`() {
        Places.shortRegion("US-VT") shouldBe "VT"
        Places.shortRegion("CA-QC") shouldBe "QC"
        Places.shortRegion("Bavaria") shouldBe "Bavaria"
        Places.shortRegion(null) shouldBe null
        Places.regionName("US-VT") shouldBe "Vermont"
        Places.regionName("Bavaria") shouldBe null
    }

    @Test
    fun `networks follow the alias list`() {
        listOf("BM", "bm", "Brandmeister", "BrandMeister", "brand meister").forEach { Places.network(it) shouldBe "BrandMeister" }
        Places.network("DMR-plus") shouldBe "DMR+"
        Places.network("DMRplus") shouldBe "DMR+"
        Places.network("tgif") shouldBe "TGIF"
        Places.network("DMR-MARC") shouldBe "DMR-MARC"
        Places.network("NEDECN") shouldBe "NEDECN"
        Places.network("None") shouldBe null
        Places.network(" ") shouldBe null
    }

    @Test
    fun `normalizing twice changes nothing`() {
        listOf("Vermont", "US-VT", "Bavaria", "Québec").forEach { Places.region(Places.region(it, "US"), "US") shouldBe Places.region(it, "US") }
        listOf("BM", "NEDECN", "DMR+").forEach { Places.network(Places.network(it)) shouldBe Places.network(it) }
        listOf("United States", "Atlantis").forEach { Places.country(Places.country(it)) shouldBe Places.country(it) }
    }
}
