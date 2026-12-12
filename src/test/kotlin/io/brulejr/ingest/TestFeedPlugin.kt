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

package io.brulejr.ingest

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourcePlugin
import io.brulejr.pluginapi.source.SourceRepeater
import io.brulejr.pluginapi.source.StoragePolicy
import java.net.URI

/**
 * A feed for tests: fetches its `url` setting through [SourceContext.http] and reads one DMR
 * repeater per line, `key,callsign,rx MHz,tx MHz`.
 */
class TestFeedPlugin : SourcePlugin {
    override val descriptor = PluginDescriptor(
        ID, "1.0.0", PluginKind.SOURCE, "Test feed", "A feed for tests",
        listOf(ParameterSpec("url", "URL", ParameterType.Text(maxLength = 500), required = true)),
    )
    override val storagePolicy = StoragePolicy.PERSIST

    override fun fetch(ctx: SourceContext): SourceBatch {
        val text = ctx.http.get(URI(ctx.params.text("url")!!), emptyMap()).use { it.body.readAllBytes().toString(Charsets.UTF_8) }
        val repeaters = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val (key, callsign, rx, tx) = line.split(',').map { it.trim() }
            SourceRepeater(
                nativeKey = key,
                callsign = callsign,
                name = "$callsign feed",
                rxHz = hz(rx),
                txHz = hz(tx),
                mode = RepeaterMode.DMR,
                colorCode = 1,
                network = "BM",
            )
        }
        return SourceBatch(repeaters = repeaters)
    }

    companion object {
        const val ID = "source-test-feed"

        private fun hz(mhz: String): Long = mhz.toBigDecimal().movePointRight(6).longValueExact()
    }
}
