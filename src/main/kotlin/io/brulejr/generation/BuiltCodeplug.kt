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

package io.brulejr.generation

import io.brulejr.catalog.CandidateSelection
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.report.ReportEntry

/**
 * A recipe's codeplug before the fit to a device: what [CodeplugBuilder] makes for a generation
 * and for the preview (ADR-0032, ADR-0044).
 *
 * @property selection what the recipe selected from the pool
 * @property ir the codeplug after expansion, the transform chain and the recipe's common edits (ADR-0045)
 * @property entries the report entries of selection, expansion, the transforms and the common edits, in order
 * @property expanded the codeplug after expansion, before the transform chain: the preview's raw view (ADR-0044)
 * @property expandedEntries the report entries of selection and expansion, the first of [entries]
 * @property transformed the codeplug after the transform chain, before the common edits
 */
data class BuiltCodeplug(
    val selection: CandidateSelection,
    val ir: CodeplugIR,
    val entries: List<ReportEntry>,
    val expanded: CodeplugIR,
    val expandedEntries: List<ReportEntry>,
    val transformed: CodeplugIR,
)
