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

package io.brulejr.catalog

import java.time.Instant

/**
 * One repeater as the viewer sees it ([fields]: the merged values with their edits) beside the
 * merged values ([merged]), with every source's record, the sources' talkgroup plans ([plans]),
 * the plan in use for the viewer ([plan]) and the sources' disagreements.
 */
data class RepeaterDetail(
    val id: Long,
    val owned: Boolean,
    val manual: Boolean,
    val merged: RepeaterFields,
    val fields: RepeaterFields,
    val edits: Map<String, String?>,
    val hidden: Boolean,
    val planEdited: Boolean,
    val retiredAt: Instant?,
    val updatedAt: Instant,
    val provenance: List<Provenance<RepeaterFields>>,
    val plans: List<PlanEntry>,
    val plan: List<PlanEntry>,
    val conflicts: List<FieldConflict>,
) {
    val rxMhz: String get() = formatMhz(fields.rxHz)
    val txMhz: String get() = formatMhz(fields.txHz)

    /** Whether the viewer's plan can hold talkgroups: DMR or mixed repeaters. */
    val digital: Boolean get() = fields.mode != "FM"
}
