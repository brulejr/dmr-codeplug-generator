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

import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.report.ReportEntry

/**
 * A recipe's codeplug fitted to one of its radios (ADR-0045): fit, that radio's edits, then the
 * fit again, so the radio's edits apply to what the radio holds and a pool grown since can't
 * break it.
 *
 * @property input the codeplug fitted once: what the radio layer's edits apply to
 * @property edited [input] with the radio layer's edits, before the second fit; what its checks look at
 * @property ir the codeplug fitted again: what the target prepares and writes
 * @property entries the report entries of the fit, the radio's edits, the second fit and its settings, in order
 * @property settings the radio layer's radio-only settings resolved over [ir] (ADR-0047)
 */
data class FittedCodeplug(
    val input: CodeplugIR,
    val edited: CodeplugIR,
    val ir: CodeplugIR,
    val entries: List<ReportEntry>,
    val settings: ResolvedSettings = ResolvedSettings.NONE,
)
