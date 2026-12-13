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

package io.brulejr.pluginapi

import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class PluginDescriptorTest {

    private fun descriptor(
        id: String,
        version: String = "1.0.0",
        name: String = "Test",
        kind: PluginKind = PluginKind.TARGET,
        parameters: List<ParameterSpec> = emptyList(),
    ) = PluginDescriptor(id, version, kind, name, "A test plugin", parameters)

    @ParameterizedTest
    @ValueSource(strings = ["target-qdmr", "source-csv-import", "transform-core", "x", "target-gd168"])
    fun `accepts module-style ids`(id: String) {
        descriptor(id).id shouldBe id
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "Target-qdmr", "target_qdmr", "target qdmr", "-target", "target-", "target--qdmr", "1target"])
    fun `rejects other ids`(id: String) {
        shouldThrow<IllegalArgumentException> { descriptor(id) }.message shouldContain "must match"
    }

    @Test
    fun `requires a version and a name`() {
        shouldThrow<IllegalArgumentException> { descriptor("target-qdmr", version = " ") }
        shouldThrow<IllegalArgumentException> { descriptor("target-qdmr", name = "") }
    }

    @Test
    fun `parameter keys are unique`() {
        val spec = ParameterSpec("radiusKm", "Radius", ParameterType.Distance(500.0))
        shouldThrow<IllegalArgumentException> { descriptor("transform-x", parameters = listOf(spec, spec)) }
            .message shouldContain "duplicate parameter keys"
    }

    @Test
    fun `only sources and targets take uploads`() {
        val upload = ParameterSpec("file", "File", ParameterType.Upload(listOf(".csv")))
        descriptor("source-csv-import", kind = PluginKind.SOURCE, parameters = listOf(upload))
        descriptor("target-x", kind = PluginKind.TARGET, parameters = listOf(upload))
        shouldThrow<IllegalArgumentException> { descriptor("transform-x", kind = PluginKind.TRANSFORM, parameters = listOf(upload)) }
    }
}
