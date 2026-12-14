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

package io.brulejr.plugins.source.nedecn

import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.source.AssignmentKind

/**
 * What one repeater's own page says (ADR-0040): its radio settings and its talkgroup plan.
 * The trustee's name and e-mail address on the page are not read.
 */
data class NedecnPage(
    val callsign: String?,
    val rxHz: Long?,
    val offsetHz: Long?,
    val colorCode: Int?,
    val plan: List<Entry>,
) {
    /** One plan line: `Time Slot #1 – Group Call 3172 = Northeast`, `*` after the name for PTT activation. */
    data class Entry(val timeslot: Timeslot, val number: Int, val name: String?, val kind: AssignmentKind)
}
