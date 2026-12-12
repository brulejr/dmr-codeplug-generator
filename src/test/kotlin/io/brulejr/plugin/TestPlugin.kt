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

package io.brulejr.plugin

import io.brulejr.pluginapi.Plugin
import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.source.ContactDownload
import io.brulejr.pluginapi.source.ContactFilter
import io.brulejr.pluginapi.source.ContactSourcePlugin
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourcePlugin
import io.brulejr.pluginapi.source.StoragePolicy
import io.brulejr.pluginapi.target.ArtifactSink
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetContext
import io.brulejr.pluginapi.target.TargetPlugin
import io.brulejr.pluginapi.target.WriteReport
import io.brulejr.pluginapi.transform.TransformContext
import io.brulejr.pluginapi.transform.TransformPlugin
import java.io.InputStream

/** A plugin of the given kind that does nothing, for registry tests. */
fun TestPlugin(
    id: String,
    kind: PluginKind = PluginKind.TARGET,
    parameters: List<ParameterSpec> = emptyList(),
): Plugin {
    val descriptor = PluginDescriptor(id, "1.0.0", kind, "Test $id", "A plugin for tests", parameters)
    return when (kind) {
        PluginKind.SOURCE -> object : SourcePlugin {
            override val descriptor = descriptor
            override val storagePolicy = StoragePolicy.PERSIST
            override fun fetch(ctx: SourceContext) = SourceBatch()
        }
        PluginKind.CONTACT_SOURCE -> object : ContactSourcePlugin {
            override val descriptor = descriptor
            override val download = ContactDownload("https://contacts.example.test/users.csv", "$id.csv")
            override fun read(input: InputStream, filter: ContactFilter, skipped: (String) -> Unit) = emptySequence<PrivateContact>()
        }
        PluginKind.TRANSFORM -> object : TransformPlugin {
            override val descriptor = descriptor
            override fun apply(input: CodeplugIR, params: ParameterValues, ctx: TransformContext) = input
        }
        PluginKind.TARGET -> object : TargetPlugin {
            override val descriptor = descriptor
            override val deviceProfiles = listOf(DeviceProfile("generic", "Generic"))
            override fun write(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink, ctx: TargetContext) =
                WriteReport(emptyList())
        }
    }
}
