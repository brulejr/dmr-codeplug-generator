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

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.target.ArtifactSink
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetContext
import io.brulejr.pluginapi.target.TargetPlugin
import io.brulejr.pluginapi.target.WriteReport

/** A made-up target with a setting and a required base file; writes both back out. */
class BaseFileTarget : TargetPlugin {
    override val descriptor = PluginDescriptor(
        ID, "1.0", PluginKind.TARGET, "Base file", "A made-up radio built from a base file",
        parameters = listOf(
            ParameterSpec("label", "Label", ParameterType.Text(maxLength = 10, pattern = "[A-Z]+"), default = "PLAIN"),
            ParameterSpec("base", "Base file", ParameterType.Upload(listOf(".txt")), required = true, help = "A made-up base codeplug"),
        ),
    )
    override val deviceProfiles = listOf(DeviceProfile(PROFILE, "Base-file radio"))

    override fun write(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink, ctx: TargetContext): WriteReport {
        val base = ctx.file("base")!!.open().use { it.readAllBytes().toString(Charsets.UTF_8) }
        out.file(FILE).bufferedWriter().use { it.write("${ctx.params.text("label")}\n$base") }
        return WriteReport(files = listOf(FILE), counts = emptyMap())
    }

    companion object {
        const val ID = "target-base-file"
        const val PROFILE = "base-radio"
        const val FILE = "out.txt"
    }
}
