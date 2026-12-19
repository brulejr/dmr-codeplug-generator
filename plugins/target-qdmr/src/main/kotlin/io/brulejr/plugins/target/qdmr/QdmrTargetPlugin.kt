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
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.ArtifactSink
import io.brulejr.pluginapi.target.DeviceFeature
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
        name = "qdmr / dmrconf",
        description = "A qdmr ${QdmrYamlWriter.FORMAT_VERSION} YAML codeplug, for qdmr or dmrconf to write to the radio, " +
            "or for the RadioFoundry Codeplug Editor.",
        // Radio-wide, so set on the recipe page rather than per channel (ADR-0047); unset, as before.
        parameters = listOf(
            ParameterSpec(
                QdmrYamlWriter.MIC_GAIN, "Mic gain", ParameterType.Integer(1, 10),
                help = "The microphone gain, or the digital one where the radio has two, on qdmr's scale of 1 to 10, " +
                    "which the radio rounds to its own. Unset, 3.",
            ),
            ParameterSpec(
                QdmrYamlWriter.FM_MIC_GAIN, "FM mic gain", ParameterType.Integer(1, 10),
                help = "The analog microphone gain, where the radio has one apart from the digital one (the DM-32UV does).",
            ),
            ParameterSpec(
                QdmrYamlWriter.TX_TIMER, "TX timer (seconds)", ParameterType.Integer(0, 500),
                help = "How long one transmission may last; 0 turns the timer off. The DM-32UV holds up to 500 seconds. Unset, the radio's.",
            ),
        ),
    )

    override val deviceProfiles = listOf(GENERIC, DM32UV, D168UV, RADIOFOUNDRY)

    /**
     * The radio-only channel settings qdmr 0.15 writes (ADR-0047), checked by encoding and decoding
     * with dmrconf: power in the radio's levels, RX only, TX admit and, on FM channels, squelch.
     */
    override fun channelSettings(profile: DeviceProfile): List<ParameterSpec> {
        val levels = SETTING_POWERS[profile.id] ?: Power.entries
        return listOf(
            ParameterSpec(
                QdmrYamlWriter.POWER, "Power",
                ParameterType.Choice(levels.map { ParameterOption(it.name.lowercase(), QdmrYamlWriter.power(it)) }),
                help = "The radio's own power level. Unset, the channel's power is mapped to the radio's.",
            ),
            ParameterSpec(QdmrYamlWriter.RX_ONLY, "RX only", ParameterType.Bool, default = "false"),
            ParameterSpec(
                QdmrYamlWriter.TX_ADMIT, "TX admit",
                ParameterType.Choice(
                    listOf(
                        ParameterOption("always", "Always"),
                        ParameterOption("channelFree", "Channel free"),
                        ParameterOption("colorCodeFree", "Color code free"),
                    ),
                ),
                help = "When the radio lets you transmit. Unset: color code free on DMR channels, always on FM ones.",
            ),
            ParameterSpec(
                QdmrYamlWriter.SQUELCH, "Squelch level", ParameterType.Integer(0, 10),
                help = "FM channels only, on qdmr's scale of 0 to 10, which the radio rounds to its own. Unset, the radio's.",
            ),
        )
    }

    override fun write(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink, ctx: TargetContext): WriteReport {
        if (ctx.deviceProfile.id == RADIOFOUNDRY.id) return writeRadioFoundry(ir, contacts, out, ctx)
        val codeplug = withPowersOf(ir, ctx)
        out.file(datafill.fileName).use { it.write(QdmrYamlWriter().write(codeplug, ctx::channelSettings, ctx.params).toByteArray(Charsets.UTF_8)) }
        val written = CallsignDbWriter().write(contacts.iterator()) { out.file(CALLSIGN_DB) }
        out.file(README).use { it.write(readme(ctx.deviceProfile, codeplug.settings.dmrId, written).toByteArray(Charsets.UTF_8)) }
        val files = listOf(datafill.fileName) + (if (written > 0) listOf(CALLSIGN_DB) else emptyList()) + README
        return WriteReport(
            files = files,
            counts = buildMap {
                put("channels", codeplug.channels.size)
                put("zones", codeplug.zones.size)
                put("scanLists", codeplug.scanLists.size)
                put("rxGroupLists", codeplug.rxGroupLists.size)
                put("talkgroups", codeplug.talkgroups.size)
                if (written > 0) put("contacts", written)
            },
        )
    }

    /**
     * The codeplug for the RadioFoundry Codeplug Editor (ADR-0031): qdmr YAML with the boot text
     * in qdmr's `boot` block, no scan lists (the editor drops them; the radio scans a zone), and
     * the contacts as a RadioID `user.csv` for the editor's DMR ID Database tab. Its README says
     * how to load both.
     */
    private fun writeRadioFoundry(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink, ctx: TargetContext): WriteReport {
        if (ir.scanLists.isNotEmpty()) {
            ctx.report.add(
                ReportEntry(
                    Severity.INFO, ReportStage.WRITE, "SCAN_LISTS_DROPPED", "${ir.scanLists.size} scan lists",
                    "RadioFoundry has no scan lists; the radio scans the channels of a zone, so none are written",
                ),
            )
        }
        val codeplug = ir.copy(
            scanLists = emptyList(),
            channels = ir.channels.map { channel ->
                when (channel) {
                    is DigitalChannel -> channel.copy(scanListId = null)
                    is AnalogChannel -> channel.copy(scanListId = null)
                }
            },
        )
        out.file(datafill.fileName).use {
            it.write(QdmrYamlWriter(bootSection = true).write(codeplug, ctx::channelSettings, ctx.params).toByteArray(Charsets.UTF_8))
        }
        val written = RadioIdUsersWriter().write(contacts.iterator()) { out.file(USERS_CSV) }
        out.file(README).use { it.write(radioFoundryReadme(written).toByteArray(Charsets.UTF_8)) }
        return WriteReport(
            files = listOf(datafill.fileName) + (if (written > 0) listOf(USERS_CSV) else emptyList()) + README,
            counts = buildMap {
                put("channels", codeplug.channels.size)
                put("zones", codeplug.zones.size)
                put("rxGroupLists", codeplug.rxGroupLists.size)
                put("talkgroups", codeplug.talkgroups.size)
                if (written > 0) put("contacts", written)
            },
        )
    }

    private fun radioFoundryReadme(contacts: Int): String = buildString {
        val file = datafill.fileName
        appendLine("Codeplug for a radio running RadioFoundry")
        appendLine()
        appendLine("Use the Codeplug Editor at https://radiofoundry.org/codeplug/ in Chrome or Edge, with")
        appendLine("the radio on its programming cable:")
        appendLine()
        appendLine("1. Read the radio, so the editor holds its settings and DMR ID database.")
        appendLine("2. Open $file. It replaces the channels, zones, talkgroups, RX group lists and")
        appendLine("   the radio name and boot text; the radio's other settings stay as read.")
        if (contacts > 0) {
            appendLine("3. On the DMR ID Database tab, import $USERS_CSV ($contacts contacts, in the")
            appendLine("   columns of RadioID.net's user.csv). If the database is too big for the radio,")
            appendLine("   the editor offers to cut it to fit when you write.")
            appendLine("4. Write to the radio.")
        } else {
            appendLine("3. Write to the radio.")
        }
        appendLine()
        appendLine("RadioFoundry has no scan lists: the radio scans the channels of a zone.")
    }

    /**
     * Channels at a power the radio lacks get the nearest it has (medium and above to high, below to low),
     * with one report entry per power changed.
     */
    private fun withPowersOf(ir: CodeplugIR, ctx: TargetContext): CodeplugIR {
        val powers = POWERS[ctx.deviceProfile.id] ?: return ir
        val changed = mutableMapOf<Power, Int>()
        val channels = ir.channels.map { channel ->
            if (channel.power in powers) return@map channel
            val power = if (channel.power >= Power.MID) powers.max() else powers.min()
            changed.merge(channel.power, 1, Int::plus)
            when (channel) {
                is DigitalChannel -> channel.copy(power = power)
                is AnalogChannel -> channel.copy(power = power)
            }
        }
        changed.forEach { (power, count) ->
            val to = if (power >= Power.MID) powers.max() else powers.min()
            ctx.report.add(
                ReportEntry(
                    Severity.INFO, ReportStage.WRITE, "POWER_MAPPED", "${power.name.lowercase()} power",
                    "$count channels written at ${to.name.lowercase()} power, as ${ctx.deviceProfile.name} has only " +
                        powers.joinToString(" and ") { it.name.lowercase() },
                ),
            )
        }
        return ir.copy(channels = channels)
    }

    /**
     * How to write the codeplug and, when there are contacts, the call-sign database, with the radio's
     * dmrconf name when the profile has one. dmrconf 0.15 checks a codeplug against the radio but writes it
     * even when the check finds critical problems, so the README says to back up first and to stop at a
     * "Crit" line. The database command passes the radio's DMR ID, so a radio too small for the whole
     * database keeps the contacts whose IDs share its leading digits; and it warns that dmrconf 0.15's
     * progress bar stays at 0% while it writes (the bar follows the radio's read progress, and writing the
     * database reports none).
     */
    private fun readme(profile: DeviceProfile, dmrId: Int, contacts: Int): String {
        val radio = DMRCONF_RADIOS[profile.id] ?: "<radio>"
        val yaml = datafill.fileName
        return buildString {
            appendLine("Codeplug for qdmr and dmrconf")
            appendLine()
            appendLine("$yaml is the codeplug. Open it in qdmr and write it to the radio from there, or")
            appendLine("use dmrconf, which comes with qdmr. With the radio connected, first save what is on it:")
            appendLine()
            appendLine("    dmrconf read --radio=$radio radio-backup.yaml")
            appendLine()
            appendLine("then write the codeplug:")
            appendLine()
            appendLine("    dmrconf write --radio=$radio --verbose $yaml")
            appendLine()
            appendLine("dmrconf checks the codeplug against the radio before it writes, but it writes even")
            appendLine("when the check fails. If it prints a line with \"Crit\", the radio may be left")
            appendLine("unusable: write radio-backup.yaml back the same way and send the output in.")
            appendLine("Give dmrconf only $yaml or a backup it made; it cannot read other files.")
            if (radio == "<radio>") {
                appendLine()
                appendLine("Replace <radio> with your radio's name; \"dmrconf --list-radios\" lists them, for")
                appendLine("example dm32uv for the Baofeng DM-32UV.")
            }
            if (contacts > 0) {
                appendLine()
                appendLine()
                appendLine("DMR contacts for qdmr's call-sign database")
                appendLine()
                appendLine("$CALLSIGN_DB holds $contacts contacts in the format qdmr reads. Write them with:")
                appendLine()
                appendLine("    dmrconf write-db --radio=$radio --id=$dmrId --database=$CALLSIGN_DB")
                appendLine()
                appendLine("--id is the codeplug's DMR ID: if the radio cannot hold every contact, dmrconf keeps")
                appendLine("those whose IDs share the most leading digits with it.")
                appendLine()
                appendLine("dmrconf's progress bar stays at 0% while it writes the database, and it returns")
                appendLine("without a message when it is done. An error says \"Could not upload call-sign DB\".")
                appendLine("To watch the write instead, add --verbose.")
                appendLine()
                appendLine("The radio keeps the contacts apart from the codeplug, so writing $yaml")
                appendLine("leaves them in place, and writing them leaves the codeplug in place.")
            }
        }
    }

    companion object {
        const val ID = "target-qdmr"
        const val CALLSIGN_DB = "callsign-db.json"
        const val README = "README.txt"
        const val USERS_CSV = "radioid-users.csv"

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

        /**
         * The Radioddity GD-168, an AnyTone AT-D168UV, with the limits of qdmr 0.15.1
         * (`d168uv_limits.cc`; ADR-0030): 4,000 channels, 250 zones, 250 scan lists of 31
         * channels, 250 RX group lists of 64 talkgroups, 10,000 talkgroups, a 500,000-entry
         * call-sign database, 16-character names. qdmr allows 250 channels per zone; the GD-168
         * manual says 160, which is used.
         */
        val D168UV = DeviceProfile(
            id = "d168uv",
            name = "Radioddity GD-168 (AnyTone AT-D168UV)",
            limits = DeviceLimits(
                maxChannels = 4000,
                maxZones = 250,
                maxChannelsPerZone = 160,
                maxScanLists = 250,
                maxChannelsPerScanList = 31,
                maxRxGroupLists = 250,
                maxTalkgroupsPerRxGroupList = 64,
                maxTalkgroups = 10_000,
                maxContacts = 500_000,
                channelNameLength = 16,
                zoneNameLength = 16,
                scanListNameLength = 16,
                rxGroupListNameLength = 16,
                talkgroupNameLength = 16,
            ),
        )

        /**
         * A radio running RadioFoundry firmware, such as the Baofeng DM-32UV, written for the
         * RadioFoundry Codeplug Editor (ADR-0031). Limits are the editor's, the same on every
         * RadioFoundry radio (`site/static/js/codeplug/records.js`): 1,024 channels, 68 zones of
         * 80 channels, 1,024 contacts (talkgroups), 76 RX group lists of 32, 16-character names.
         * Scan lists are not written. The DMR ID database has no fixed size: the editor cuts it
         * to the radio's room.
         */
        val RADIOFOUNDRY = DeviceProfile(
            id = "radiofoundry",
            name = "RadioFoundry firmware (e.g. Baofeng DM-32UV)",
            limits = DeviceLimits(
                maxChannels = 1024,
                maxZones = 68,
                maxChannelsPerZone = 80,
                maxRxGroupLists = 76,
                maxTalkgroupsPerRxGroupList = 32,
                maxTalkgroups = 1024,
                channelNameLength = 16,
                zoneNameLength = 16,
                scanListNameLength = 16,
                rxGroupListNameLength = 16,
                talkgroupNameLength = 16,
            ),
            // No scan lists: the editor drops them, so the codeplug editor offers no scan list layout (ADR-0050).
            features = setOf(DeviceFeature.ANALOG, DeviceFeature.DMR, DeviceFeature.DUAL_TIMESLOT),
        )

        /** dmrconf's `--radio` name for each profile that is one radio. */
        private val DMRCONF_RADIOS = mapOf(DM32UV.id to "dm32uv", D168UV.id to "d168uv")

        /** The powers a radio has, where it lacks some; qdmr 0.15.1 gives the AT-D168UV low and high only. */
        private val POWERS = mapOf(D168UV.id to listOf(Power.LOW, Power.HIGH))

        /** The power levels a `power` setting offers, by profile; the others offer qdmr's five. */
        private val SETTING_POWERS = mapOf(
            D168UV.id to listOf(Power.LOW, Power.HIGH),
            DM32UV.id to listOf(Power.LOW, Power.MID, Power.HIGH),
        )
    }
}
