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

import io.brulejr.pluginapi.PluginKind
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class PluginServiceTest {

    private fun service(vararg plugins: TestPlugin, required: List<String> = emptyList()) =
        PluginService(plugins.toList(), PluginDatafill(required))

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
}
