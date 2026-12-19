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
package io.brulejr.plugins.transform.core

import io.brulejr.pluginapi.candidate.CandidateRepeater
import io.brulejr.pluginapi.radio.Bands
import io.brulejr.pluginapi.radio.RepeaterMode

/**
 * The group names the Zones and Scan lists transforms share, so a scan list per network or band is named as the
 * zone per network or band would be (ADR-0050).
 */
internal object Groups {
    /** Named when a channel has no repeater or band to group it by. */
    const val OTHER = "Other"

    /** The repeater's network, `FM` for an FM repeater without one, else [OTHER]. */
    fun network(repeater: CandidateRepeater): String = repeater.network ?: if (repeater.mode == RepeaterMode.FM) "FM" else OTHER

    /** The band of [rxHz], or [OTHER] outside the bands radios here cover. */
    fun band(rxHz: Long): String = Bands.of(rxHz).ifEmpty { OTHER }
}
