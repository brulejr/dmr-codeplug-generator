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

import io.brulejr.pluginapi.Plugin
import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class PluginServiceTest {

    private fun service(vararg plugins: Plugin, required: List<String> = emptyList()) =
        PluginService(plugins.toList(), PluginDatafill(required))

    @Test
    fun `plugins start on, and a required plugin cannot be switched off`() {
        val service = service(TestPlugin("target-qdmr", PluginKind.TARGET), required = listOf("target-qdmr"))

        service.isEnabled("target-qdmr") shouldBe true
        service.switches().single().required shouldBe true
        shouldThrow<IllegalArgumentException> { service.switch("target-qdmr", false, null) }
        shouldThrow<NoSuchElementException> { service.switch("target-missing", false, null) }
    }

    @Test
    fun `starts with no plugins`() {
        val service = service()
        service.descriptors().shouldBeEmpty()
        service.missingRequired().shouldBeEmpty()
        service.countsByKind() shouldContainExactly PluginKind.entries.associateWith { 0 }
    }

    @Test
    fun `orders descriptors by kind then id`() {
        val service = service(
            TestPlugin("target-qdmr", PluginKind.TARGET),
            TestPlugin("source-radioid", PluginKind.SOURCE),
            TestPlugin("source-csv-import", PluginKind.SOURCE),
        )
        service.descriptors().map { it.id } shouldContainExactly
            listOf("source-csv-import", "source-radioid", "target-qdmr")
    }

    @Test
    fun `counts plugins by kind`() {
        val service = service(
            TestPlugin("source-a", PluginKind.SOURCE),
            TestPlugin("source-b", PluginKind.SOURCE),
            TestPlugin("target-a", PluginKind.TARGET),
        )
        service.countsByKind() shouldContainExactly mapOf(
            PluginKind.SOURCE to 2,
            PluginKind.CONTACT_SOURCE to 0,
            PluginKind.TRANSFORM to 0,
            PluginKind.TARGET to 1,
        )
    }

    @Test
    fun `refuses two plugins with the same id`() {
        shouldThrow<IllegalStateException> {
            service(TestPlugin("target-qdmr"), TestPlugin("target-qdmr", PluginKind.SOURCE))
        }.message shouldContain "target-qdmr"
    }

    @Test
    fun `reports required plugins that are not loaded`() {
        val service = service(
            TestPlugin("target-qdmr"),
            required = listOf("target-qdmr", "source-radioid", "source-csv-import", "source-radioid"),
        )
        service.missingRequired() shouldContainExactly listOf("source-csv-import", "source-radioid")
    }

    @Test
    fun `refuses a plugin whose kind does not match what it implements`() {
        val mislabelled = object : Plugin {
            override val descriptor = PluginDescriptor("target-odd", "1.0.0", PluginKind.TARGET, "Odd", "Implements nothing")
        }
        shouldThrow<IllegalStateException> { service(mislabelled) }.message shouldContain "implements no plugin interface"
    }

    @Test
    fun `refuses a parameter default that fails its own rules`() {
        val plugin = TestPlugin(
            "transform-bad",
            PluginKind.TRANSFORM,
            listOf(ParameterSpec("radiusKm", "Radius", ParameterType.Distance(100.0), default = "500")),
        )
        shouldThrow<IllegalStateException> { service(plugin) }.message shouldContain "default of 'radiusKm' is invalid: must be at most 100 km"
    }

    @Test
    fun `lists plugins by interface`() {
        val service = service(
            TestPlugin("source-a", PluginKind.SOURCE),
            TestPlugin("contacts-a", PluginKind.CONTACT_SOURCE),
            TestPlugin("transform-a", PluginKind.TRANSFORM),
            TestPlugin("target-a", PluginKind.TARGET),
        )
        service.sources().map { it.descriptor.id } shouldContainExactly listOf("source-a")
        service.contactSources().map { it.descriptor.id } shouldContainExactly listOf("contacts-a")
        service.transforms().map { it.descriptor.id } shouldContainExactly listOf("transform-a")
        service.targets().map { it.descriptor.id } shouldContainExactly listOf("target-a")
    }

    @Test
    fun `parses parameters against the named plugin`() {
        val service = service(
            TestPlugin("transform-a", PluginKind.TRANSFORM, listOf(ParameterSpec("count", "Count", ParameterType.Integer(min = 1)))),
        )
        service.parseParameters("transform-a", mapOf("count" to "3"))
            .shouldBeInstanceOf<ParameterResult.Valid>().values.integer("count") shouldBe 3L
        service.parseParameters("transform-a", mapOf("count" to "0")).shouldBeInstanceOf<ParameterResult.Invalid>()
        shouldThrow<NoSuchElementException> { service.parseParameters("transform-missing", emptyMap()) }
    }

    @Test
    fun `the plugin checks its values as a whole once each passes its spec`() {
        var checked = 0
        val plugin = object : io.brulejr.pluginapi.transform.TransformPlugin {
            override val descriptor = TestPlugin("transform-b", PluginKind.TRANSFORM, listOf(ParameterSpec("count", "Count", ParameterType.Integer(min = 1)))).descriptor
            override fun apply(input: io.brulejr.pluginapi.ir.CodeplugIR, params: io.brulejr.pluginapi.parameter.ParameterValues, ctx: io.brulejr.pluginapi.transform.TransformContext) = input
            override fun check(params: io.brulejr.pluginapi.parameter.ParameterValues): Map<String, String> {
                checked++
                return if (params.integer("count") == 13L) mapOf("count" to "line 1: unlucky") else emptyMap()
            }
        }
        val service = service(plugin)
        service.parseParameters("transform-b", mapOf("count" to "3")).shouldBeInstanceOf<ParameterResult.Valid>()
        service.parseParameters("transform-b", mapOf("count" to "13")).shouldBeInstanceOf<ParameterResult.Invalid>().errors shouldContainExactly
            listOf(ParameterError("count", "line 1: unlucky"))
        checked shouldBe 2
        // Values that fail their spec are not given to the plugin.
        service.parseParameters("transform-b", mapOf("count" to "0")).shouldBeInstanceOf<ParameterResult.Invalid>()
        checked shouldBe 2
    }
}
