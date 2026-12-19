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

package io.brulejr.plugins.target.anytonecps

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.naming.DuplicateChannelNames
import io.brulejr.pluginapi.naming.NameFit
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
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
 * Step 5e: the Radioddity GD-168 (an AnyTone AT-D168UV) as the CSV set its own CPS imports
 * through an `.LST` file (ADR-0030, ADR-0033). With a base export uploaded, its settings
 * files and `.LST` numbering are carried along and the generated files replace theirs.
 */
class AnytoneCpsTargetPlugin : TargetPlugin {

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.TARGET,
        name = "AnyTone CPS (Windows CSV import)",
        description = "CSV files and an .LST for the AnyTone CPS to import, such as the Radioddity GD-168's: channels, " +
            "zones, talkgroups, RX group lists, scan lists, your DMR ID and, when the recipe has them, contacts.",
        parameters = listOf(
            ParameterSpec(
                BASE_EXPORT, "Base export", ParameterType.Upload(listOf(".zip")),
                help = "Optional. A ZIP of a folder the CPS exported (its .LST and CSV files). Its settings files are " +
                    "carried into each codeplug, and the generated files replace their own.",
            ),
        ),
    )

    override val deviceProfiles = listOf(GD168)

    override fun channelSettings(profile: DeviceProfile): List<ParameterSpec> = AnytoneCpsWriter.CHANNEL_SETTINGS

    /** A `Local` talkgroup when there is none, and the CPS's names, a repeated channel name an error (ADR-0052). */
    override fun prepare(ir: CodeplugIR, ctx: TargetContext): CodeplugIR = withCpsNames(withTalkgroup(ir, ctx), ctx)

    override fun write(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink, ctx: TargetContext): WriteReport {
        val codeplug = prepare(ir, ctx)
        reportPowers(codeplug, ctx)
        val written = linkedMapOf<String, Int>()
        AnytoneCpsWriter().write(codeplug, ctx::channelSettings).forEach { (name, text) ->
            out.file(name).use { it.write(text.toByteArray(Charsets.US_ASCII)) }
            written[name] = FILE_NUMBERS.getValue(name)
        }
        val contactCount = AnytoneContactsWriter().write(contacts.iterator()) { out.file(AnytoneContactsWriter.FILE) }
        if (contactCount > 0) written[AnytoneContactsWriter.FILE] = FILE_NUMBERS.getValue(AnytoneContactsWriter.FILE)

        val base = ctx.file(BASE_EXPORT)?.let { file ->
            BaseExport.read(file).also {
                if (it == null) {
                    ctx.report.add(
                        ReportEntry(
                            Severity.WARN, ReportStage.WRITE, "BASE_EXPORT_IGNORED", file.filename,
                            "the base export holds no .LST file, so only the generated files are written",
                        ),
                    )
                }
            }
        }
        val listed = if (base == null) written.map { (name, number) -> number to name } else withBase(base, written, out, ctx)
        out.file(LST).use { it.write(lst(listed).toByteArray(Charsets.US_ASCII)) }
        out.file(README).use { it.write(readme(base != null, contactCount, listed.size).toByteArray(Charsets.US_ASCII)) }
        return WriteReport(
            files = listed.map { it.second } + LST + README,
            counts = buildMap {
                put("channels", codeplug.channels.size)
                put("zones", codeplug.zones.size)
                put("scanLists", codeplug.scanLists.size)
                put("rxGroupLists", codeplug.rxGroupLists.size)
                put("talkgroups", codeplug.talkgroups.size)
                if (contactCount > 0) put("contacts", contactCount)
            },
        )
    }

    /**
     * The `.LST` entries with the base export: its files in its order and numbers, the generated ones in place of
     * theirs, its other files copied; generated files it does not list go at the end under the export's numbers.
     */
    private fun withBase(base: BaseExport, written: Map<String, Int>, out: ArtifactSink, ctx: TargetContext): List<Pair<Int, String>> {
        val generated = written.keys.associateBy { it.lowercase() }
        val listed = mutableListOf<Pair<Int, String>>()
        var copied = 0
        base.entries.forEach { (number, name) ->
            val own = generated[name.lowercase()]
            when {
                own != null -> listed += number to own
                !SAFE_NAME.matches(name) -> ctx.report.add(
                    ReportEntry(Severity.WARN, ReportStage.WRITE, "BASE_FILE_SKIPPED", name, "the base export's .LST names a file that cannot be copied"),
                )
                name.lowercase() in OWN_FILES && name.lowercase() != AnytoneContactsWriter.FILE.lowercase() -> Unit
                base.copy(name) { out.file(name) } -> {
                    listed += number to name
                    copied++
                }
                else -> ctx.report.add(
                    ReportEntry(Severity.WARN, ReportStage.WRITE, "BASE_FILE_MISSING", name, "the base export's .LST names it, but the ZIP lacks it; it is left out"),
                )
            }
        }
        written.filterKeys { name -> listed.none { it.second == name } }.forEach { (name, number) -> listed += number to name }
        ctx.report.add(
            ReportEntry(
                Severity.INFO, ReportStage.WRITE, "BASE_EXPORT_USED", "$copied files",
                "copied from the base export with its .LST numbering; the generated files replace theirs",
            ),
        )
        return listed
    }

    /** The codeplug with a talkgroup to name in every channel's Contact: `Local` (9) when it has none. */
    private fun withTalkgroup(ir: CodeplugIR, ctx: TargetContext): CodeplugIR {
        if (ir.talkgroups.isNotEmpty()) return ir
        ctx.report.add(
            ReportEntry(
                Severity.INFO, ReportStage.WRITE, "TALKGROUP_ADDED", "Local",
                "talkgroup Local (group call 9) added, as the CPS needs a contact for every channel",
            ),
        )
        return ir.copy(talkgroups = listOf(TalkgroupContact(id = "tg-local-9", name = "Local", number = 9)))
    }

    /**
     * Every name as plain ASCII without separators and within the radio's lengths; unique in its kind, but for channel
     * names, which are never renamed: a repeated one is reported as an error (ADR-0052).
     */
    private fun withCpsNames(ir: CodeplugIR, ctx: TargetContext): CodeplugIR {
        val limits = ctx.deviceProfile.limits
        fun names(kind: String, names: List<String>, max: Int?, unique: Boolean = true): List<String> {
            val plain = names.map { AnytoneText.clean(it).ifEmpty { "-" } }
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
        val min = ir.channels.count { it.power == Power.MIN && !ctx.channelSettings(it.id).has(AnytoneCpsWriter.POWER) }
        if (min > 0) {
            ctx.report.add(
                ReportEntry(
                    Severity.INFO, ReportStage.WRITE, "POWER_MAPPED", "min power",
                    "$min channels written at low power, the CPS's lowest (low, middle, high, turbo)",
                ),
            )
        }
    }

    private fun lst(entries: List<Pair<Int, String>>): String = buildString {
        append(entries.size).append("\r\n")
        entries.forEach { (number, name) -> append(number).append(",\"").append(name).append("\"\r\n") }
    }

    private fun readme(withBase: Boolean, contacts: Int, files: Int): String = buildString {
        appendLine("Radioddity GD-168 codeplug for the radio's own CPS")
        appendLine()
        appendLine("For the radio's Windows CPS only. dmrconf and qdmr cannot read these files, and")
        appendLine("dmrconf writes an empty codeplug when given one. For dmrconf or qdmr, add the")
        appendLine("\"qdmr / dmrconf\" target to the recipe instead: it gives a codeplug.yaml.")
        appendLine()
        appendLine("Unzip these files into one folder. In the CPS, read the radio first, then import:")
        appendLine("the import asks for an .LST file; choose $LST, which lists the $files CSV files")
        appendLine("to read. Then write the codeplug to the radio.")
        appendLine()
        if (withBase) {
            appendLine("The settings files come from your base export, unchanged; the channels, zones,")
            appendLine("talkgroups, RX group lists, scan lists and your DMR ID are generated.")
            if (contacts == 0) appendLine("The base export's DMR contacts are kept, as the recipe has none.")
        } else {
            appendLine("Only the generated files are listed, under the numbers the CPS's own export uses.")
            appendLine("If the CPS refuses that, upload a base export (a ZIP of a folder the CPS")
            appendLine("exported) in the recipe's settings for this target: its settings files are then")
            appendLine("carried along and the .LST lists them all.")
        }
        if (contacts > 0) {
            appendLine()
            appendLine("${AnytoneContactsWriter.FILE} holds $contacts DMR contacts.")
        }
        appendLine()
        appendLine("Check analog channels with CTCSS or DCS tones after the import: tones are written")
        appendLine("as 88.5 and D023N, a spelling not yet confirmed against the CPS.")
    }

    companion object {
        /** Why the CPS needs every channel name unique, for the duplicate channel name error. */
        private const val DUPLICATE_WHY = "the CPS lists each zone's channels by name, so every zone would hold the first of them"

        const val ID = "target-anytone-cps"
        const val BASE_EXPORT = "baseExport"
        const val LST = "codeplug.LST"
        const val README = "README.txt"

        /** The file numbers of the CPS's own export `.LST` (ADR-0033). */
        val FILE_NUMBERS = mapOf(
            AnytoneCpsWriter.CHANNELS to 0,
            AnytoneCpsWriter.RADIO_IDS to 1,
            AnytoneCpsWriter.ZONES to 2,
            AnytoneCpsWriter.SCAN_LISTS to 3,
            AnytoneCpsWriter.TALKGROUPS to 5,
            AnytoneCpsWriter.RX_GROUP_LISTS to 8,
            AnytoneContactsWriter.FILE to 15,
        )
        private val OWN_FILES = FILE_NUMBERS.keys.map { it.lowercase() }.toSet()
        private val SAFE_NAME = Regex("^[A-Za-z0-9_][A-Za-z0-9_ .()-]{0,99}$")

        /** The GD-168's limits, as `target-qdmr`'s `d168uv` profile has them (ADR-0030). */
        val GD168 = DeviceProfile(
            id = "gd168",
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
                channelNameLength = AnytoneCpsWriter.NAME_LENGTH,
                zoneNameLength = AnytoneCpsWriter.NAME_LENGTH,
                scanListNameLength = AnytoneCpsWriter.NAME_LENGTH,
                rxGroupListNameLength = AnytoneCpsWriter.NAME_LENGTH,
                talkgroupNameLength = AnytoneCpsWriter.NAME_LENGTH,
            ),
            // its CPS lists zone members by channel name (ADR-0052).
            channelNames = ChannelNameScope.CODEPLUG,
        )
    }
}
