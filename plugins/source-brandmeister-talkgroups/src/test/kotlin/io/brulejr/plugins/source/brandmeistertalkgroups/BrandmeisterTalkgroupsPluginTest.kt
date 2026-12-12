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

package io.brulejr.plugins.source.brandmeistertalkgroups

import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourceHttp
import io.brulejr.pluginapi.source.SourceResponse
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.net.URI
import java.time.Instant

/** A recorded slice of BrandMeister's `/v2/talkgroup`, with a few broken entries added. */
class BrandmeisterTalkgroupsPluginTest {
    private val plugin = BrandmeisterTalkgroupsPlugin(BrandmeisterTalkgroupsDatafill(url = "https://bm.example.test/v2/talkgroup"))
    private val recorded = javaClass.getResource("/talkgroups.json")!!.readBytes()

    private class Context(private val body: ByteArray) : SourceContext {
        val requests = mutableListOf<Pair<URI, Map<String, String>>>()
        val warnings = mutableListOf<String>()
        override val params = ParameterValues(emptyMap())
        override val upload = null
        override val lastSuccessfulRun: Instant? = null
        override val http = SourceHttp { uri, headers ->
            requests += uri to headers
            SourceResponse(200, emptyMap(), ByteArrayInputStream(body))
        }
        override fun warn(message: String, line: Int?) {
            warnings += message
        }
    }

    @Test
    fun `every talkgroup is read with its name on the BrandMeister network`() {
        val ctx = Context(recorded)

        val batch = plugin.fetch(ctx)

        ctx.requests.single().first shouldBe URI("https://bm.example.test/v2/talkgroup")
        ctx.requests.single().second["Accept"] shouldBe "application/json"
        batch.talkgroups shouldContainExactly listOf(
            SourceTalkgroup("BrandMeister", 91, "Worldwide"),
            SourceTalkgroup("BrandMeister", 93, "North America"),
            SourceTalkgroup("BrandMeister", 3100, "USA - Nationwide"),
            SourceTalkgroup("BrandMeister", 3133, "New Hampshire"),
            SourceTalkgroup("BrandMeister", 3150, "Vermont"),
            SourceTalkgroup("BrandMeister", 31501, null),
            SourceTalkgroup("BrandMeister", 3181, null),
        )
        batch.repeaters shouldBe emptyList()
        ctx.warnings shouldContainExactly listOf("'not-a-number' is not a talkgroup number; left out", "'99999999' is not a talkgroup number; left out")
    }

    @Test
    fun `an answer that is not the list fails the run`() {
        shouldThrow<IllegalArgumentException> { plugin.fetch(Context("<html>".toByteArray())) }.message!! shouldContain "not JSON"
        shouldThrow<IllegalArgumentException> { plugin.fetch(Context("[1, 2]".toByteArray())) }.message!! shouldContain "not a JSON object"
        shouldThrow<IllegalArgumentException> { plugin.fetch(Context("{}".toByteArray())) }.message!! shouldContain "empty"
    }

    @Test
    fun `it is a shared feed with no settings and credits BrandMeister`() {
        plugin.descriptor.parameters shouldBe emptyList()
        plugin.descriptor.terms!!.attributionUrl shouldBe "https://brandmeister.network/"
    }
}
