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

package io.brulejr.plugin

import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.GeoPoint
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/** Step 1a exit criterion: parameter parsing and validation (ADR-0018). */
class ParameterParserTest {

    private fun valid(specs: List<ParameterSpec>, raw: Map<String, String>): ParameterValues =
        ParameterParser.parse(specs, raw).shouldBeInstanceOf<ParameterResult.Valid>().values

    private fun errors(specs: List<ParameterSpec>, raw: Map<String, String>): List<ParameterError> =
        ParameterParser.parse(specs, raw).shouldBeInstanceOf<ParameterResult.Invalid>().errors

    private fun one(type: ParameterType, required: Boolean = false, default: String? = null) =
        listOf(ParameterSpec("value", "Value", type, required = required, default = default))

    private fun error(type: ParameterType, text: String): String = errors(one(type), mapOf("value" to text)).single().message

    @Nested
    inner class Presence {
        @Test
        fun `a required value must be given`() {
            errors(one(ParameterType.Text(), required = true), emptyMap()) shouldContainExactly
                listOf(ParameterError("value", "is required"))
        }

        @Test
        fun `blank counts as not given`() {
            errors(one(ParameterType.Text(), required = true), mapOf("value" to "   ")).single().message shouldBe "is required"
            valid(one(ParameterType.Text()), mapOf("value" to "")).has("value") shouldBe false
        }

        @Test
        fun `values are trimmed`() {
            valid(one(ParameterType.Text()), mapOf("value" to "  hello  ")).text("value") shouldBe "hello"
        }

        @Test
        fun `a missing value takes the default, read by the same rules`() {
            valid(one(ParameterType.Integer(), default = "25"), emptyMap()).integer("value") shouldBe 25L
            valid(one(ParameterType.Integer(), required = true, default = "25"), emptyMap()).integer("value") shouldBe 25L
            valid(one(ParameterType.Integer(), default = "25"), mapOf("value" to "7")).integer("value") shouldBe 7L
        }

        @Test
        fun `unknown keys are errors, after the specs' own errors`() {
            val specs = listOf(
                ParameterSpec("first", "First", ParameterType.Integer(), required = true),
                ParameterSpec("second", "Second", ParameterType.Integer()),
            )
            errors(specs, mapOf("second" to "x", "zeta" to "1", "alpha" to "2")).map { it.key } shouldContainExactly
                listOf("first", "second", "alpha", "zeta")
        }

        @Test
        fun `no specs and no values is valid`() {
            valid(emptyList(), emptyMap()) shouldBe ParameterValues.EMPTY
        }
    }

    @Nested
    inner class Text {
        @Test
        fun `length and pattern are checked`() {
            val type = ParameterType.Text(maxLength = 5, pattern = "[A-Z0-9]+")
            valid(one(type), mapOf("value" to "AB12")).text("value") shouldBe "AB12"
            error(type, "ABCDEF") shouldBe "must be at most 5 characters"
            error(type, "ab") shouldBe "is not in the expected format"
        }

        @Test
        fun `the pattern must match the whole value`() {
            error(ParameterType.Text(pattern = "[0-9]+"), "12a") shouldBe "is not in the expected format"
        }

        @Test
        fun `a block of lines keeps its breaks as newlines`() {
            val block = ParameterType.Text(maxLength = 10, lines = 3)
            valid(one(block), mapOf("value" to "a => b\r\nc\rd\n")).text("value") shouldBe "a => b\nc\nd"
            // A break counts one character, as the browser's textarea counts it.
            valid(one(block), mapOf("value" to "abcd\r\nefgh\r\n")).text("value") shouldBe "abcd\nefgh"
            error(block, "abcd\r\nefgh\r\n1") shouldBe "must be at most 10 characters"
            valid(one(ParameterType.Text()), mapOf("value" to "a\r\nb")).text("value") shouldBe "a\r\nb"
        }
    }

    @Nested
    inner class Numbers {
        @ParameterizedTest
        @CsvSource("0,0", "42,42", "+7,7", "-3,-3", "007,7")
        fun `integers`(text: String, expected: Long) {
            valid(one(ParameterType.Integer()), mapOf("value" to text)).integer("value") shouldBe expected
        }

        @ParameterizedTest
        @ValueSource(strings = ["1.5", "1e3", "12a", "1,000", "--1"])
        fun `not integers`(text: String) {
            error(ParameterType.Integer(), text) shouldBe "must be a whole number"
        }

        @Test
        fun `integer bounds and overflow`() {
            val type = ParameterType.Integer(min = 1, max = 10)
            error(type, "0") shouldBe "must be at least 1"
            error(type, "11") shouldBe "must be at most 10"
            error(ParameterType.Integer(), "99999999999999999999") shouldBe "is too large"
        }

        @ParameterizedTest
        @CsvSource("12.5,12.5", "0.25,0.25", ".5,0.5", "-3,-3.0", "7.,7.0")
        fun `decimals`(text: String, expected: Double) {
            valid(one(ParameterType.Decimal()), mapOf("value" to text)).decimal("value") shouldBe expected
        }

        @ParameterizedTest
        @ValueSource(strings = ["1e3", "12,5", "abc", "NaN", "Infinity", "."])
        fun `not decimals`(text: String) {
            error(ParameterType.Decimal(), text) shouldBe "must be a number, such as 12.5"
        }

        @Test
        fun `decimal bounds`() {
            val type = ParameterType.Decimal(min = 0.0, max = 1.0)
            error(type, "-0.1") shouldBe "must be at least 0"
            error(type, "1.5") shouldBe "must be at most 1"
        }
    }

    @Nested
    inner class Bool {
        @ParameterizedTest
        @CsvSource("true,true", "TRUE,true", "on,true", "false,false", "False,false")
        fun `yes and no`(text: String, expected: Boolean) {
            valid(one(ParameterType.Bool), mapOf("value" to text)).bool("value") shouldBe expected
        }

        @Test
        fun `not given is false, anything else is an error`() {
            valid(one(ParameterType.Bool), emptyMap()).bool("value") shouldBe false
            error(ParameterType.Bool, "yes") shouldBe "must be true or false"
        }
    }

    @Nested
    inner class Choice {
        private val options = listOf(ParameterOption("BM", "BrandMeister"), ParameterOption("TGIF", "TGIF"), ParameterOption("local", "Local"))

        @Test
        fun `a single choice`() {
            valid(one(ParameterType.Choice(options)), mapOf("value" to "TGIF")).choice("value") shouldBe "TGIF"
            error(ParameterType.Choice(options), "BM,TGIF") shouldBe "takes one option"
            error(ParameterType.Choice(options), "DMRX") shouldBe "has no option DMRX; choose from BM, TGIF, local"
        }

        @Test
        fun `multiple choices are comma-separated, without repeats`() {
            val type = ParameterType.Choice(options, multiple = true)
            valid(one(type), mapOf("value" to " BM , local,BM ")).choices("value") shouldContainExactly listOf("BM", "local")
            error(type, "BM,nope,also") shouldBe "has no option nope, also; choose from BM, TGIF, local"
        }

        @Test
        fun `option values are case sensitive`() {
            error(ParameterType.Choice(options), "bm") shouldBe "has no option bm; choose from BM, TGIF, local"
        }
    }

    @Nested
    inner class Places {
        @Test
        fun `a position is latitude,longitude`() {
            valid(one(ParameterType.GeoPoint), mapOf("value" to "42.36, -71.06")).geoPoint("value") shouldBe GeoPoint(42.36, -71.06)
        }

        @ParameterizedTest
        @ValueSource(strings = ["42.36", "42.36,-71.06,0", "north,west", "42.36;-71.06"])
        fun `malformed positions`(text: String) {
            withClue(text) { error(ParameterType.GeoPoint, text) shouldBe "must be latitude,longitude, such as 42.36,-71.06" }
        }

        @Test
        fun `positions off the globe`() {
            error(ParameterType.GeoPoint, "91,0") shouldBe "is not a position: latitude 91.0 is outside -90 to 90"
        }

        @Test
        fun `distances are positive kilometres up to the maximum`() {
            val type = ParameterType.Distance(maxKm = 250.0)
            valid(one(type), mapOf("value" to "40")).distanceKm("value") shouldBe 40.0
            error(type, "0") shouldBe "must be more than 0 km"
            error(type, "300") shouldBe "must be at most 250 km"
        }
    }

    @Nested
    inner class Uploads {
        @Test
        fun `an upload takes no value and is not reported missing`() {
            val specs = listOf(ParameterSpec("file", "File", ParameterType.Upload(listOf(".csv")), required = true))
            valid(specs, emptyMap()) shouldBe ParameterValues.EMPTY
            errors(specs, mapOf("file" to "data.csv")).single().message shouldBe "is a file upload, not a value"
        }
    }

    @Test
    fun `every problem is reported at once`() {
        val specs = listOf(
            ParameterSpec("centre", "Centre", ParameterType.GeoPoint, required = true),
            ParameterSpec("radiusKm", "Radius", ParameterType.Distance(500.0), required = true),
            ParameterSpec("network", "Network", ParameterType.Choice(listOf(ParameterOption("BM", "BrandMeister")))),
        )
        errors(specs, mapOf("radiusKm" to "-5", "network" to "TGIF")).map { it.key } shouldContainExactly
            listOf("centre", "radiusKm", "network")
    }
}
