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

import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourceHttp
import io.brulejr.pluginapi.source.SourceUpload
import java.time.Instant

/**
 * What a source plugin gets for one run. Collects its warnings, keeping at most
 * [maxWarnings] and counting the rest. Network access for sources arrives with the first
 * feed plugins (M3); until then [http] refuses.
 */
class RunContext(
    override val params: ParameterValues,
    override val upload: SourceUpload?,
    override val lastSuccessfulRun: Instant?,
    private val maxWarnings: Int,
) : SourceContext {
    private val kept = mutableListOf<RunWarning>()
    private var dropped = 0

    override val http = SourceHttp { _, _ -> throw UnsupportedOperationException("sources cannot reach the network yet") }

    override fun warn(message: String, line: Int?) {
        if (kept.size < maxWarnings) kept += RunWarning(line, message) else dropped++
    }

    /** The warnings, plus one counting those not kept. */
    fun warnings(): List<RunWarning> =
        if (dropped == 0) kept.toList() else kept + RunWarning(message = "and $dropped more warnings")
}
