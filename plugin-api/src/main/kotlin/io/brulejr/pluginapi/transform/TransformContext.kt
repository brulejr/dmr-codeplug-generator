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

package io.brulejr.pluginapi.transform

import io.brulejr.pluginapi.candidate.Candidate
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.target.DeviceProfile

/** What a transform gets besides the IR (ADR-0011). */
interface TransformContext {
    val deviceProfile: DeviceProfile
    val report: ReportSink

    /**
     * The recipe target the chain runs for, as `plugin/profile` (such as `target-dm32uv-cps/dm32uv`); null for the
     * codeplug before it is fitted to a radio (ADR-0052, amendment for 17a).
     */
    val target: String? get() = null

    /** The candidate a channel came from (its `provenance.candidateId`), for city, network or location. */
    fun candidate(id: String): Candidate?
}
