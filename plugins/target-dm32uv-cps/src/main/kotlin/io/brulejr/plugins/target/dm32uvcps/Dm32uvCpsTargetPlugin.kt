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

package io.brulejr.plugins.target.dm32uvcps

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.naming.DuplicateChannelNames
import io.brulejr.pluginapi.naming.NameFit
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.ArtifactSink
import io.brulejr.pluginapi.target.ChannelNameScope
import io.brulejr.pluginapi.target.DeviceLimits
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetContext
import io.brulejr.pluginapi.target.TargetPlugin
import io.brulejr.pluginapi.target.WriteReport

/**
 * Step 5c: the Baofeng DM-32UV as the CSV files its own CPS imports, so the radio can be
 * programmed without qdmr (ADR-0030). The CPS links channels, talkgroups, RX group lists and
 * scan lists by name, so the target first makes every name plain text, and every name but a channel's unique; a
 * repeated channel name is an error for the recipe to fix (ADR-0052).
 */
class Dm32uvCpsTargetPlugin : TargetPlugin {

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.TARGET,
        name = "DM-32UV CPS (Windows CSV import)",
        description = "CSV files for the Baofeng DM-32UV's own CPS to import: channels, zones, talkgroups, " +
            "RX group lists, scan lists, your DMR ID and, when the recipe has them, contacts.",
    )

    override val deviceProfiles = listOf(DM32UV)

    override fun channelSettings(profile: DeviceProfile): List<ParameterSpec> = Dm32uvCpsWriter.CHANNEL_SETTINGS

    /** The CPS's names, a repeated channel name an error (ADR-0052). */
    override fun prepare(ir: CodeplugIR, ctx: TargetContext): CodeplugIR = withCpsNames(ir, ctx)

    override fun write(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink, ctx: TargetContext): WriteReport {
        val codeplug = prepare(ir, ctx)
        reportPowers(codeplug, ctx)
        val files = Dm32uvCpsWriter().write(codeplug, ctx::channelSettings)
        files.forEach { (name, text) -> out.file(name).use { it.write(text.toByteArray(Charsets.US_ASCII)) } }
        val written = Dm32uvContactsWriter().write(contacts.iterator()) { out.file(Dm32uvContactsWriter.FILE) }
        out.file(README).use { it.write(readme(written).toByteArray(Charsets.US_ASCII)) }
        return WriteReport(
            files = files.keys.toList() + listOfNotNull(Dm32uvContactsWriter.FILE.takeIf { written > 0 }) + README,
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
     * Every name as plain ASCII without separators and within the radio's lengths; unique in its kind, but for channel
     * names, which are never renamed: a repeated one is reported as an error (ADR-0052).
     */
    private fun withCpsNames(ir: CodeplugIR, ctx: TargetContext): CodeplugIR {
        val limits = ctx.deviceProfile.limits
        fun names(kind: String, names: List<String>, max: Int?, unique: Boolean = true): List<String> {
            val plain = names.map { CpsText.clean(it).ifEmpty { "-" } }
            val fitted = if (unique) NameFit.unique(plain, max) else plain.map { NameFit.shorten(it, max) }
            names.zip(fitted).filter { (old, new) -> old != new }.forEach { (old, new) ->
                ctx.report.add(
                    ReportEntry(
                        Severity.INFO, ReportStage.WRITE, "CPS_NAME", old,
                        "$kind written as \"$new\": the CPS links records by name, so names are plain text" + if (unique) " and unique" else "",
                    ),
                )
            }
            return fitted
        }
        // Channel names are the recipe's to make unique, with the Channels transform's zone suffix (ADR-0052).
        val channelNames = names("channel", ir.channels.map { it.name }, limits.channelNameLength, unique = false)
        DuplicateChannelNames.report(ir, channelNames, ctx.deviceProfile.channelNames, DUPLICATE_WHY, ctx.report)
        val zoneNames = names("zone", ir.zones.map { it.name }, limits.zoneNameLength)
        val scanNames = names("scan list", ir.scanLists.map { it.name }, limits.scanListNameLength)
        val groupNames = names("RX group list", ir.rxGroupLists.map { it.name }, limits.rxGroupListNameLength)
        val talkgroupNames = names("talkgroup", ir.talkgroups.map { it.name }, limits.talkgroupNameLength)
        return ir.copy(
            channels = ir.channels.mapIndexed { i, channel ->
                when (channel) {
                    is DigitalChannel -> channel.copy(name = channelNames[i])
                    is AnalogChannel -> channel.copy(name = channelNames[i])
                }
            },
            zones = ir.zones.mapIndexed { i, zone -> zone.copy(name = zoneNames[i]) },
            scanLists = ir.scanLists.mapIndexed { i, list -> list.copy(name = scanNames[i]) },
            rxGroupLists = ir.rxGroupLists.mapIndexed { i, list -> list.copy(name = groupNames[i]) },
            talkgroups = ir.talkgroups.mapIndexed { i, tg -> tg.copy(name = talkgroupNames[i]) },
        )
    }

    private fun reportPowers(ir: CodeplugIR, ctx: TargetContext) {
        ir.channels.filterNot { ctx.channelSettings(it.id).has(Dm32uvCpsWriter.POWER) }.groupingBy { it.power }.eachCount().filterKeys { it == Power.MIN || it == Power.MAX }.forEach { (power, count) ->
            ctx.report.add(
                ReportEntry(
                    Severity.INFO, ReportStage.WRITE, "POWER_MAPPED", "${power.name.lowercase()} power",
                    "$count channels written at ${Dm32uvCpsWriter.power(power).lowercase()} power, as the CPS has only " +
                        "high, middle and low",
                ),
            )
        }
    }

    private fun readme(contacts: Int): String = buildString {
        appendLine("Baofeng DM-32UV codeplug for the radio's own CPS")
        appendLine()
        appendLine("For the radio's Windows CPS only. dmrconf and qdmr cannot read these files, and")
        appendLine("dmrconf writes an empty codeplug when given one. For dmrconf or qdmr, add the")
        appendLine("\"qdmr / dmrconf\" target to the recipe instead: it gives a codeplug.yaml.")
        appendLine()
        appendLine("These CSV files use the layout of the CPS's own export. Start from a codeplug read")
        appendLine("from the radio (never File > New), then import them in this order, because each one")
        appendLine("refers to names from the ones before it:")
        appendLine()
        appendLine("    1. ${Dm32uvCpsWriter.DMR_IDS}        your DMR ID, which every channel transmits with")
        appendLine("    2. ${Dm32uvCpsWriter.TALKGROUPS}")
        appendLine("    3. ${Dm32uvCpsWriter.RX_GROUP_LISTS}")
        appendLine("    4. ${Dm32uvCpsWriter.CHANNELS}")
        appendLine("    5. ${Dm32uvCpsWriter.ZONES}")
        appendLine("    6. ${Dm32uvCpsWriter.SCAN_LISTS}")
        if (contacts > 0) appendLine("    7. ${Dm32uvContactsWriter.FILE}     $contacts DMR contacts")
        appendLine()
        appendLine("Channels name their scan list, and scan lists name their channels. If the CPS")
        appendLine("drops the channels' scan lists because none existed yet, import")
        appendLine("${Dm32uvCpsWriter.CHANNELS} once more after ${Dm32uvCpsWriter.SCAN_LISTS}.")
        appendLine()
        appendLine("Check analog channels with CTCSS or DCS tones after the import: tones are written")
        appendLine("as 100.0 and D023N, a spelling not yet confirmed against the CPS. Then write the")
        appendLine("codeplug to the radio.")
    }

    companion object {
        /** Why the CPS needs every channel name unique, for the duplicate channel name error. */
        private const val DUPLICATE_WHY = "the CPS lists each zone's channels by name, so every zone would hold the first of them"

        const val ID = "target-dm32uv-cps"
        const val README = "README.txt"

        /** The DM-32UV's limits, as qdmr 0.15.1 gives them (the same radio as `target-qdmr`'s `dm32uv`). */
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
                channelNameLength = Dm32uvCpsWriter.NAME_LENGTH,
                zoneNameLength = 16,
                scanListNameLength = 11,
                rxGroupListNameLength = 11,
                talkgroupNameLength = 16,
            ),
            // its CPS lists zone members by channel name (ADR-0052).
            channelNames = ChannelNameScope.CODEPLUG,
        )
    }
}
