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
package io.brulejr.plugins.transform.core

import io.brulejr.pluginapi.ir.Zone
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/** Zone codes for the zone suffix (ADR-0052). On a golden mismatch the actual output is left in `build/golden-actual/zone-codes/`. */
class ZoneCodesTest {

    @Test
    fun `codes match the golden file for single-word, multi-word, camel-case, state-prefixed and numbered names`() {
        val names = listOf(
            "Manchester", "Boston", "Oak", "Simplex", "Other", "All",
            "Boston Metro", "Mount Washington", "Madeup Falls Hilltop", "North South East West Central",
            "NH BrkMtn", "VT Burke", "VT Sampleton", "NH VT ME", "US-VT Madeup Ridge",
            "BrandMeister", "DMR-MARC", "FM", "UHF", "VHF", "Zone 12", "TG3150", "2m Calling",
            "---", "Çà va",
        )
        val actual = names.joinToString("") { "$it => ${ZoneCodes.candidates(it).first()}\n" }
        val expected = javaClass.getResource("/golden/zone-codes/first-choice.txt")?.readText()
        if (actual != expected) {
            val dir = Path.of("build", "golden-actual", "zone-codes").also(Files::createDirectories)
            Files.writeString(dir.resolve("first-choice.txt"), actual)
        }
        actual shouldBe expected
    }

    @Test
    fun `every candidate is 1 to 5 capitals and digits, without repeats`() {
        listOf("Manchester", "NH BrkMtn", "Oak", "Zone 12", "---").forEach { name ->
            val all = ZoneCodes.candidates(name)
            all.forEach { it shouldMatch Regex("^[A-Z0-9]{1,5}$") }
            all.distinct().size shouldBe all.size
        }
    }

    @Test
    fun `codes are unique ignoring case, the first zone by id keeping a shared first choice`() {
        val zones = listOf(zone("z-b", "Manchester"), zone("z-a", "Manchester"), zone("z-c", "Boston"))
        val codes = ZoneCodes.assign(zones, emptyList())
        codes.of("z-a") shouldBe "MNCHS"
        codes.of("z-b") shouldBe ZoneCodes.candidates("Manchester")[1]
        codes.of("z-c") shouldBe "BOSTN"
        codes.codes.map { it.zone.id } shouldContainExactly listOf("z-b", "z-a", "z-c")
    }

    @Test
    fun `a new zone changes only the codes of zones that collide with it`() {
        val before = listOf(zone("z-1", "Manchester"), zone("z-2", "Boston"), zone("z-3", "Concord"))
        val after = ZoneCodes.assign(before + zone("z-0", "Boston"), emptyList())
        val old = ZoneCodes.assign(before, emptyList())
        after.of("z-1") shouldBe old.of("z-1")
        after.of("z-3") shouldBe old.of("z-3")
        // z-0 sorts first, so it takes BSTN and the zone it collides with moves on.
        after.of("z-0") shouldBe "BOSTN"
        (after.of("z-2") == old.of("z-2")) shouldBe false
    }

    @Test
    fun `pinned codes win, and the zone whose first choice a pin takes moves on`() {
        val zones = listOf(zone("z-1", "NH BrkMtn"), zone("z-2", "Manchester"))
        val codes = ZoneCodes.assign(zones, ZoneCodes.parse("nh brkmtn => mnchs\nGone => GONE"))
        codes.of("z-1") shouldBe "MNCHS"
        codes.of("z-2") shouldBe ZoneCodes.candidates("Manchester")[1]
        codes.codes.first().pin?.line shouldBe 1
        codes.unusedPins.map { it.zone } shouldContainExactly listOf("Gone")
    }

    @Test
    fun `a pinned name shared by two zones goes to the first by id`() {
        val codes = ZoneCodes.assign(listOf(zone("z-2", "Boston"), zone("z-1", "Boston")), ZoneCodes.parse("Boston => BOS"))
        codes.of("z-1") shouldBe "BOS"
        codes.of("z-2") shouldBe "BOSTN"
    }

    @Test
    fun `pins are read with comments and blank lines skipped, codes uppercased`() {
        ZoneCodes.parse("# mine\n\nNH BrkMtn => bkmt\n").map { it.zone to it.code } shouldContainExactly listOf("NH BrkMtn" to "BKMT")
        ZoneCodes.parse(null).shouldBeEmpty()
    }

    @Test
    fun `bad pins are refused, naming the line`() {
        ZoneCodes.problem("Boston BSTN") shouldBe "line 1: has no =>, as in zone name => CODE"
        ZoneCodes.problem(" => BOS") shouldBe "line 1: has no zone name before =>"
        ZoneCodes.problem("Boston => BOSTON") shouldBe "line 1: the code \"BOSTON\" is not 1 to 5 letters and digits"
        ZoneCodes.problem("Boston => B-1") shouldBe "line 1: the code \"B-1\" is not 1 to 5 letters and digits"
        ZoneCodes.problem("Boston => BOS\n\nboston => BTN") shouldBe "line 3: zone \"boston\" is pinned on line 1 too"
        ZoneCodes.problem("Boston => BOS\nConcord => bos") shouldBe "line 2: code \"BOS\" is pinned on line 1 too"
        shouldThrow<IllegalArgumentException> { ZoneCodes.parse("x") }
    }

    private fun zone(id: String, name: String) = Zone(id, name, emptyList())
}
