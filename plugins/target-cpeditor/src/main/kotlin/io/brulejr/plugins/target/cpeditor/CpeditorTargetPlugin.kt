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

package io.brulejr.plugins.target.cpeditor

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.ir.Zone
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
import io.brulejr.pluginapi.target.TargetFile
import io.brulejr.pluginapi.target.TargetPlugin
import io.brulejr.pluginapi.target.WriteReport
import tools.jackson.core.JacksonException
import tools.jackson.core.util.DefaultIndenter
import tools.jackson.core.util.DefaultPrettyPrinter
import tools.jackson.core.util.Separators
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

/**
 * Step 5f: the Radioddity DB25-D as a CPEditor `.json` codeplug (ADR-0030, ADR-0034). It is built from the owner's
 * own codeplug, uploaded once as the base: its channels, zones, contacts, RX groups and scan lists are replaced, and
 * every other setting is kept.
 */
class CpeditorTargetPlugin(private val mapper: JsonMapper = JsonMapper()) : TargetPlugin {

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.TARGET,
        name = "CPEditor",
        description = "A CPEditor .json codeplug, such as the Radioddity DB25-D's, built from your own: its channels, " +
            "zones, contacts, RX groups and scan lists are generated, and every other setting is kept.",
        parameters = listOf(
            ParameterSpec(
                BASE_CODEPLUG, "Base codeplug", ParameterType.Upload(listOf(".json")), required = true,
                help = "A codeplug CPEditor saved from your radio. Its settings are kept in each generated codeplug.",
            ),
        ),
    )

    override val deviceProfiles = listOf(DB25D)

    override fun channelSettings(profile: DeviceProfile): List<ParameterSpec> = CpeditorCodeplugWriter.CHANNEL_SETTINGS

    /** Every channel in a zone, and CPEditor's names, a channel repeated within a zone an error (ADR-0034, ADR-0052). */
    override fun prepare(ir: CodeplugIR, ctx: TargetContext): CodeplugIR {
        val limits = ctx.deviceProfile.limits
        return withNames(withEveryChannelZoned(ir, limits, ctx), limits, ctx)
    }

    override fun write(ir: CodeplugIR, contacts: Sequence<PrivateContact>, out: ArtifactSink, ctx: TargetContext): WriteReport {
        val file = ctx.file(BASE_CODEPLUG)
            ?: throw IllegalStateException("the DB25-D codeplug is built from your own: upload a CPEditor .json as the Base codeplug on the recipe page")
        val root = base(file, ctx)
        val limits = ctx.deviceProfile.limits
        val codeplug = withContacts(prepare(ir, ctx), contacts, limits, ctx)
        reportPowers(codeplug.ir, ctx)
        CpeditorCodeplugWriter().fill(root, codeplug.ir, codeplug.privates, ctx::channelSettings)
        resetAprsChannels(root, ctx)

        out.file(CODEPLUG).use { mapper.writer().with(PRINTER).writeValue(it, root) }
        out.file(README).use { it.write(readme(file.filename, codeplug.privates.size).toByteArray(Charsets.US_ASCII)) }
        return WriteReport(
            files = listOf(CODEPLUG, README),
            counts = buildMap {
                put("channels", codeplug.ir.channels.size)
                put("zones", codeplug.ir.zones.size)
                put("scanLists", codeplug.ir.scanLists.size)
                put("rxGroupLists", codeplug.ir.rxGroupLists.size)
                put("talkgroups", codeplug.ir.talkgroups.size)
                if (codeplug.privates.isNotEmpty()) put("contacts", codeplug.privates.size)
            },
        )
    }

    /** The base codeplug's JSON, checked to be a CPEditor codeplug. */
    private fun base(file: TargetFile, ctx: TargetContext): ObjectNode {
        val root = try {
            file.open().use { mapper.readTree(it) }
        } catch (e: JacksonException) {
            throw IllegalArgumentException("the base codeplug ${file.filename} is not valid JSON: ${e.originalMessage}")
        }
        require(root is ObjectNode && SECTIONS.all { root.get(it)?.isArray == true }) {
            "the base codeplug ${file.filename} is not a CPEditor codeplug: it lacks ${SECTIONS.joinToString()}"
        }
        val model = root.get("Device info")?.get("Model Number")?.takeIf { it.isString }?.asString()
        if (model != MODEL) {
            ctx.report.add(
                ReportEntry(
                    Severity.WARN, ReportStage.WRITE, "BASE_MODEL", model ?: "no model",
                    "the base codeplug is not from a DB25-D ($MODEL); check the result in CPEditor before writing it",
                ),
            )
        }
        return root
    }

    /** CPEditor keeps channels in zones: channels in none go to added zones, `Other`, `Other 2`, ... */
    private fun withEveryChannelZoned(ir: CodeplugIR, limits: DeviceLimits, ctx: TargetContext): CodeplugIR {
        val zoned = ir.zones.flatMap { it.channelIds }.toSet()
        val loose = ir.channels.map { it.id }.filterNot { it in zoned }
        if (loose.isEmpty()) return ir
        val added = loose.chunked(limits.maxChannelsPerZone ?: loose.size).mapIndexed { i, ids ->
            Zone("cpe-other-${i + 1}", if (i == 0) "Other" else "Other ${i + 1}", ids)
        }
        ctx.report.add(
            ReportEntry(
                Severity.INFO, ReportStage.WRITE, "ZONE_ADDED", added.joinToString { it.name },
                "${loose.size} channels in no zone put in ${added.size} added zones, as CPEditor keeps every channel in a zone",
            ),
        )
        return ir.copy(zones = ir.zones + added)
    }

    private data class Named(val ir: CodeplugIR, val privates: List<CpeditorCodeplugWriter.Contact>)

    /**
     * Every name as plain ASCII and within the radio's length; unique in its kind, but for channel names, which are
     * never renamed: one repeated within a zone is reported as an error (ADR-0052).
     */
    private fun withNames(ir: CodeplugIR, limits: DeviceLimits, ctx: TargetContext): CodeplugIR {
        fun names(kind: String, names: List<String>, max: Int?, unique: Boolean = true): List<String> {
            val plain = names.map { CpeditorText.clean(it).ifEmpty { "-" } }
            val fitted = if (unique) NameFit.unique(plain, max) else plain.map { NameFit.shorten(it, max) }
            names.zip(fitted).filter { (old, new) -> old != new }.forEach { (old, new) ->
                ctx.report.add(
                    ReportEntry(
                        Severity.INFO, ReportStage.WRITE, "CPE_NAME", old,
                        "$kind written as \"$new\": CPEditor links records by name, so names are plain text" + if (unique) " and unique" else "",
                    ),
                )
            }
            return fitted
        }
        // CPEditor keeps channels in zones and names them by zone and name, so a channel name need only be unique in
        // each zone that holds it: every site's Parrot stays Parrot. A repeat within a zone is the recipe's to fix (ADR-0052).
        val channelNames = names("channel", ir.channels.map { it.name }, limits.channelNameLength, unique = false)
        DuplicateChannelNames.report(
            ir, channelNames, ctx.deviceProfile.channelNames,
            "CPEditor names a zone's channels, and its scan lists' members, by zone and channel name", ctx.report,
        )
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

    /**
     * The private contacts for the radio's contact list, which they share with the talkgroups: they fill only the
     * room the talkgroups leave, and their names are unique with the talkgroups' (already the radio's, so unchanged).
     */
    private fun withContacts(ir: CodeplugIR, contacts: Sequence<PrivateContact>, limits: DeviceLimits, ctx: TargetContext): Named {
        val room = (limits.maxContacts ?: Int.MAX_VALUE) - ir.talkgroups.size
        val kept = mutableListOf<PrivateContact>()
        var left = 0
        contacts.forEach { if (kept.size < room) kept += it else left++ }
        if (left > 0) {
            ctx.report.add(
                ReportEntry(
                    Severity.WARN, ReportStage.WRITE, "CONTACTS_CUT", "$left contacts",
                    "left out: the DB25-D's contact list holds ${limits.maxContacts}, the ${ir.talkgroups.size} talkgroups included",
                ),
            )
        }
        val names = NameFit.unique(
            ir.talkgroups.map { it.name } + kept.map { CpeditorText.clean(it.callsign).ifEmpty { "-" } },
            limits.talkgroupNameLength,
        )
        val privates = kept.mapIndexed { i, c -> CpeditorCodeplugWriter.Contact(names[ir.talkgroups.size + i], c.dmrId) }
        return Named(ir, privates)
    }

    private fun reportPowers(ir: CodeplugIR, ctx: TargetContext) {
        listOf(Power.MIN to "low", Power.MID to "high", Power.MAX to "high").forEach { (power, as_) ->
            val count = ir.channels.count { it.power == power && !ctx.channelSettings(it.id).has(CpeditorCodeplugWriter.POWER) }
            if (count > 0) {
                ctx.report.add(
                    ReportEntry(
                        Severity.INFO, ReportStage.WRITE, "POWER_MAPPED", "${power.name.lowercase()} power",
                        "$count channels written at $as_ power, as the DB25-D has only low and high",
                    ),
                )
            }
        }
    }

    /** APRS reports name a channel by zone and channel number, which the new zones no longer match: they are turned off. */
    private fun resetAprsChannels(root: ObjectNode, ctx: TargetContext) {
        val entries = root.get("APRS")?.get("DMR channels")?.takeIf { it.isArray } ?: return
        var reset = 0
        entries.filterIsInstance<ObjectNode>().forEach { entry ->
            if (entry.get("Zone ID")?.asInt() != NO_CHANNEL || entry.get("Channel ID")?.asInt() != NO_CHANNEL) {
                entry.put("Zone ID", NO_CHANNEL).put("Channel ID", NO_CHANNEL)
                reset++
            }
        }
        if (reset > 0) {
            ctx.report.add(
                ReportEntry(
                    Severity.WARN, ReportStage.WRITE, "APRS_CHANNEL_RESET", "$reset APRS channels",
                    "the base codeplug's APRS DMR channels named channels by number, which the generated zones change; " +
                        "they are set to none, so choose them again in CPEditor",
                ),
            )
        }
    }

    private fun readme(base: String, contacts: Int): String = buildString {
        appendLine("Radioddity DB25-D codeplug for CPEditor")
        appendLine()
        appendLine("$CODEPLUG is your base codeplug, $base, with its channels, zones,")
        appendLine("talkgroups, RX groups, scan lists, radio name and DMR ID generated. Every other")
        appendLine("setting is kept as it was. Open it in CPEditor, check it, and write it to the")
        appendLine("radio.")
        appendLine()
        appendLine("Names are cut to the radio's 10 characters. The contact list holds the talkgroups")
        if (contacts > 0) appendLine("and $contacts DMR contacts.") else appendLine("only; CPEditor's Ham contacts can fetch the DMR contact database itself.")
        appendLine()
        appendLine("Check analog channels with DCS tones after opening it: inverted codes are written")
        appendLine("as 023I, a spelling not yet confirmed against CPEditor.")
    }

    companion object {
        const val ID = "target-cpeditor"
        const val BASE_CODEPLUG = "baseCodeplug"
        const val CODEPLUG = "codeplug.json"
        const val README = "README.txt"
        const val MODEL = "DB_25D"
        private const val NO_CHANNEL = 65535
        private val SECTIONS = listOf(
            CpeditorCodeplugWriter.CONTACTS, CpeditorCodeplugWriter.RX_GROUPS,
            CpeditorCodeplugWriter.SCAN_LISTS, CpeditorCodeplugWriter.ZONES,
        )

        /** Two-space indents and `"name": value`, as CPEditor saves its files. */
        private val PRINTER = DefaultPrettyPrinter(
            Separators.createDefaultInstance()
                .withObjectNameValueSpacing(Separators.Spacing.AFTER)
                .withObjectEmptySeparator("")
                .withArrayEmptySeparator(""),
        ).withArrayIndenter(DefaultIndenter("  ", "\n")).withObjectIndenter(DefaultIndenter("  ", "\n"))

        /**
         * The DB25-D's limits, from its extended manual v3.0 (§12.12 to §12.16, §13.6, specifications) and the
         * owner's codeplugs (ADR-0034). Zones and talkgroups per RX group are not confirmed.
         */
        val DB25D = DeviceProfile(
            id = "db25d",
            name = "Radioddity DB25-D (CPEditor)",
            limits = DeviceLimits(
                maxChannels = 4000,
                maxZones = 250,
                maxChannelsPerZone = 250,
                maxScanLists = 250,
                maxChannelsPerScanList = 50,
                maxRxGroupLists = 100,
                maxTalkgroupsPerRxGroupList = 32,
                maxTalkgroups = 2000,
                maxContacts = 2000,
                channelNameLength = CpeditorCodeplugWriter.NAME_LENGTH,
                zoneNameLength = CpeditorCodeplugWriter.NAME_LENGTH,
                scanListNameLength = CpeditorCodeplugWriter.NAME_LENGTH,
                rxGroupListNameLength = CpeditorCodeplugWriter.NAME_LENGTH,
                talkgroupNameLength = CpeditorCodeplugWriter.NAME_LENGTH,
            ),
            // CPEditor keeps channels in zones (ADR-0052).
            channelNames = ChannelNameScope.ZONE,
        )
    }
}
