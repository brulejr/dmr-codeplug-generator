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

package io.brulejr.pluginapi.target

import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.report.ReportSink

/** What a target gets for one write. */
interface TargetContext {
    val params: ParameterValues

    /** The profile the recipe chose; the IR already fits it. */
    val deviceProfile: DeviceProfile
    val report: ReportSink

    /** The file uploaded for the `Upload` parameter [key], or null when there is none. */
    fun file(key: String): TargetFile? = null

    /**
     * Channel [channelId]'s radio-only settings (ADR-0047), the levels resolved: the channel's own,
     * else its first zone's, else the radio's, else the setting's default. A setting with neither a
     * value nor a default is absent. None when the target offers no settings.
     */
    fun channelSettings(channelId: String): ParameterValues = ParameterValues.EMPTY
}
