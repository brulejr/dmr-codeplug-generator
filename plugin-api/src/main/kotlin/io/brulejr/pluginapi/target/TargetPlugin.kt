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

import io.brulejr.pluginapi.Plugin
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.PrivateContact

/** Writes a codeplug in one CPS's import format (PLAN.md §5.1). */
interface TargetPlugin : Plugin {
    val deviceProfiles: List<DeviceProfile>

    /**
     * The codeplug as this target writes it, for the device view of the codeplug preview (ADR-0044): its
     * names in the format's own form (plain text, unique where the format links records by name), and
     * any zones or talkgroups the format needs added, each change reported to [ctx]. It must not need
     * the target's settings or files: the preview gives it neither. The default changes nothing.
     */
    fun prepare(ir: CodeplugIR, ctx: TargetContext): CodeplugIR = ir

    /** Writes [ir] and the streamed [contacts] (read at most once) to [out], as [prepare] makes it: [write] applies [prepare] itself. */
    fun write(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink, ctx: TargetContext): WriteReport
}
