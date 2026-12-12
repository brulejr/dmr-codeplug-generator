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
import io.brulejr.pluginapi.target.ArtifactSink
import io.brulejr.pluginapi.target.DeviceLimits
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

    override val deviceProfiles = listOf(GENERIC, DM32UV)

    override fun write(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink, ctx: TargetContext): WriteReport {
        out.file(datafill.fileName).use { it.write(QdmrYamlWriter().write(ir).toByteArray(Charsets.UTF_8)) }
        val written = CallsignDbWriter().write(contacts.iterator()) { out.file(CALLSIGN_DB) }
        val files = mutableListOf(datafill.fileName)
        if (written > 0) {
            out.file(README).use { it.write(readme(ctx.deviceProfile, written).toByteArray(Charsets.UTF_8)) }
            files += listOf(CALLSIGN_DB, README)
        }
        return WriteReport(
            files = files,
            counts = buildMap {
                put("channels", ir.channels.size)
                put("zones", ir.zones.size)
                put("scanLists", ir.scanLists.size)
                put("rxGroupLists", ir.rxGroupLists.size)
                put("talkgroups", ir.talkgroups.size)
                if (written > 0) put("contacts", written)
            },
        )
    }

    /** How to load the call-sign database, with the radio's dmrconf name when the profile has one. */
    private fun readme(profile: DeviceProfile, contacts: Int): String {
        val radio = DMRCONF_RADIOS[profile.id]
        val command = "dmrconf write-db --radio=${radio ?: "<radio>"} --database=$CALLSIGN_DB"
        return buildString {
            appendLine("DMR contacts for qdmr's call-sign database")
            appendLine()
            appendLine("$CALLSIGN_DB holds $contacts contacts in the format qdmr reads. With the radio")
            appendLine("connected, write them to it with dmrconf, which comes with qdmr:")
            appendLine()
            appendLine("    $command")
            appendLine()
            if (radio == null) {
                appendLine("Replace <radio> with your radio's name; \"dmrconf --help\" lists them, for example")
                appendLine("dm32uv for the Baofeng DM-32UV.")
            } else {
                appendLine("The radio keeps the contacts apart from the codeplug, so writing ${datafill.fileName}")
                appendLine("leaves them in place, and writing them leaves the codeplug in place.")
            }
        }
    }

    companion object {
        const val ID = "target-qdmr"
        const val CALLSIGN_DB = "callsign-db.json"
        const val README = "README.txt"

        /** Any radio qdmr supports; qdmr itself checks the radio's limits when it writes. */
        val GENERIC = DeviceProfile(id = "qdmr-generic", name = "Any radio qdmr supports")

        /**
         * The Baofeng DM-32UV, with the limits of qdmr 0.15.1's DM-32UV codeplug layout
         * (`dm32uv_codeplug.hh`; ADR-0025, ADR-0029). qdmr's limit table allows 31 channels
         * per scan list where the layout holds 15; the layout's 15 is used.
         */
        val DM32UV = DeviceProfile(
            id = "dm32uv",
            name = "Baofeng DM-32UV",
            limits = DeviceLimits(
                maxChannels = 4000,
                maxZones = 250,
                maxChannelsPerZone = 64,
                maxScanLists = 31,
                maxChannelsPerScanList = 15,
                maxRxGroupLists = 32,
                maxTalkgroupsPerRxGroupList = 32,
                maxTalkgroups = 800,
                maxContacts = 50_000,
                channelNameLength = 16,
                zoneNameLength = 16,
                scanListNameLength = 11,
                rxGroupListNameLength = 11,
                talkgroupNameLength = 16,
            ),
        )

        /** dmrconf's `--radio` name for each profile that is one radio. */
        private val DMRCONF_RADIOS = mapOf(DM32UV.id to "dm32uv")
    }
}
