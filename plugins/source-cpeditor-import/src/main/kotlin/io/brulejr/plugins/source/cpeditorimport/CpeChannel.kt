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

package io.brulejr.plugins.source.cpeditorimport

import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone

/**
 * One channel of a CPEditor codeplug, read from either file format, before channels are
 * grouped into repeaters. Frequencies are the radio's (ADR-0012).
 *
 * @property zone the zone it was listed in; a channel in several zones appears once per zone
 * @property contactNumber the talkgroup or private ID of its contact, when it has one
 * @property line the CSV line, for warnings; null for JSON
 */
data class CpeChannel(
    val zone: String,
    val name: String,
    val rxHz: Long,
    val txHz: Long,
    val digital: Boolean,
    val timeslot: Timeslot? = null,
    val colorCode: Int? = null,
    val contactName: String? = null,
    val contactNumber: Int? = null,
    val contactIsGroup: Boolean = false,
    val txTone: Tone? = null,
    val rxTone: Tone? = null,
    val line: Int? = null,
) {
    /** Where it is, for warnings: `VT Burke / Bur Lcl DM`. */
    val where: String get() = "$zone / $name"
}
