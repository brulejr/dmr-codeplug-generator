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

package io.brulejr.plugins.target.qdmr

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.ArtifactSink
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetContext
import io.brulejr.pluginapi.target.TargetPlugin
import io.brulejr.pluginapi.target.WriteReport

/**
 * Writes the codeplug as qdmr's extensible YAML, which qdmr (and its `dmrconf` command) can
 * open and write to any radio it supports (ADR-0023). The DMR user list is not part of that
 * file: it goes in qdmr's separate call-sign database, which comes in M2 (ADR-0015).
 */
class QdmrTargetPlugin(private val datafill: QdmrTargetDatafill) : TargetPlugin {

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.TARGET,
        name = "qdmr",
        description = "A qdmr ${QdmrYamlWriter.FORMAT_VERSION} YAML codeplug, for qdmr or dmrconf to write to the radio.",
    )

    override val deviceProfiles = listOf(GENERIC)

    override fun write(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink, ctx: TargetContext): WriteReport {
        out.file(datafill.fileName).use { it.write(QdmrYamlWriter().write(ir).toByteArray(Charsets.UTF_8)) }
        val skipped = contacts.count()
        if (skipped > 0) {
            ctx.report.add(
                ReportEntry(
                    Severity.INFO, ReportStage.WRITE, "CONTACTS_NOT_WRITTEN", "$skipped contacts",
                    "qdmr keeps the DMR user list in its call-sign database, not in the codeplug; not written yet",
                ),
            )
        }
        return WriteReport(
            files = listOf(datafill.fileName),
            counts = mapOf(
                "channels" to ir.channels.size,
                "zones" to ir.zones.size,
                "scanLists" to ir.scanLists.size,
                "rxGroupLists" to ir.rxGroupLists.size,
                "talkgroups" to ir.talkgroups.size,
            ),
        )
    }

    companion object {
        const val ID = "target-qdmr"

        /** Any radio qdmr supports; qdmr itself checks the radio's limits when it writes. */
        val GENERIC = DeviceProfile(id = "qdmr-generic", name = "Any radio qdmr supports")
    }
}
