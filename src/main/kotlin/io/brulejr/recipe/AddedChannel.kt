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

package io.brulejr.recipe

/**
 * A channel that exists only in this recipe's codeplug (ADR-0045), added by hand in the editor.
 * Its values are stored text, checked when saved, as the pool's hand-added records are.
 *
 * @property id `hand-<n>` in the common layer, `hand-r<n>` in a radio's
 * @property zoneId the zone it was added to; it goes to `New` when that zone is gone
 * @property fields its values: `kind` (`fm` or `dmr`), `name`, `rxMhz`, `txMhz`, `power` and
 *   `scanList`; for FM `bandwidth`, `rxTone` and `txTone`; for DMR `colorCode`, `timeslot`
 *   (`1` or `2`), and the talkgroup's `network`, `talkgroup` (its number) and `talkgroupName`
 */
data class AddedChannel(val id: String, val zoneId: String?, val fields: Map<String, String?>) {
    /** `fm` or `dmr`; a function, so it is not stored beside [fields]. */
    fun kind(): String = fields["kind"] ?: FM

    companion object {
        const val FM = "fm"
        const val DMR = "dmr"
        const val PREFIX = "hand-"

        /** The prefix of a radio layer's added channels, apart from the common layer's. */
        const val RADIO_PREFIX = "hand-r"
    }
}
