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
import io.brulejr.pluginapi.ir.RxGroupList
import io.brulejr.pluginapi.ir.ScanList
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.ir.Zone

/**
 * What a generation wrote, kept as `codeplug.json` beside its report (ADR-0046): the codeplug
 * fitted and prepared as its target writes it, in the preview's tables, each channel with its
 * radio-only settings (ADR-0047). It holds no radio settings and no contacts, which are streamed
 * and counted in the report.
 *
 * @property v the document's version
 */
data class RunCodeplug(
    val v: Int = VERSION,
    val channels: List<PreviewChannel>,
    val zones: List<Zone>,
    val scanLists: List<ScanList>,
    val rxGroupLists: List<RxGroupList>,
    val talkgroups: List<TalkgroupContact>,
) {
    companion object {
        const val VERSION = 1

        /** The tables of [ir], as the target prepared it, with the channels' resolved [settings]. */
        fun of(ir: CodeplugIR, settings: ResolvedSettings = ResolvedSettings.NONE): RunCodeplug =
            RunCodeplug(VERSION, PreviewChannel.of(ir, settings), ir.zones, ir.scanLists, ir.rxGroupLists, ir.talkgroups)
    }
}
