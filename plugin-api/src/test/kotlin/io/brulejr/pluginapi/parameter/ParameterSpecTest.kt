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

package io.brulejr.pluginapi.parameter

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ParameterSpecTest {

    @Test
    fun `keys are camelCase`() {
        ParameterSpec("radiusKm", "Radius", ParameterType.Distance(100.0)).key shouldBe "radiusKm"
        listOf("RadiusKm", "radius-km", "radius_km", "1radius", "").forEach { key ->
            shouldThrow<IllegalArgumentException> { ParameterSpec(key, "Radius", ParameterType.Distance(100.0)) }
        }
    }

    @Test
    fun `nonsensical specs are refused`() {
        shouldThrow<IllegalArgumentException> { ParameterSpec("flag", "Flag", ParameterType.Bool, required = true) }
        shouldThrow<IllegalArgumentException> { ParameterSpec("file", "File", ParameterType.Upload(listOf(".csv")), default = "a.csv") }
        shouldThrow<IllegalArgumentException> { ParameterType.Integer(min = 5, max = 1) }
        shouldThrow<IllegalArgumentException> { ParameterType.Text(pattern = "[unclosed") }
        shouldThrow<IllegalArgumentException> { ParameterType.Choice(emptyList()) }
        shouldThrow<IllegalArgumentException> {
            ParameterType.Choice(listOf(ParameterOption("a", "A"), ParameterOption("a", "Again")))
        }
        shouldThrow<IllegalArgumentException> { ParameterOption("a,b", "Has a comma") }
    }

    @Test
    fun `each type names its kind for JSON`() {
        listOf(
            ParameterType.Text() to "text",
            ParameterType.Integer() to "integer",
            ParameterType.Decimal() to "decimal",
            ParameterType.Bool to "bool",
            ParameterType.Choice(listOf(ParameterOption("a", "A"))) to "choice",
            ParameterType.GeoPoint to "geoPoint",
            ParameterType.Distance(1.0) to "distance",
            ParameterType.Upload(emptyList()) to "upload",
        ).forEach { (type, kind) -> type.kind shouldBe kind }
    }

    @Test
    fun `values read back with their types`() {
        val values = ParameterValues(mapOf("n" to 3L, "on" to true, "list" to listOf("a", "b")))
        values.integer("n") shouldBe 3L
        values.bool("on") shouldBe true
        values.bool("absent") shouldBe false
        values.choices("list") shouldBe listOf("a", "b")
        values.text("absent") shouldBe null
        shouldThrow<IllegalArgumentException> { values.text("n") }
    }
}
