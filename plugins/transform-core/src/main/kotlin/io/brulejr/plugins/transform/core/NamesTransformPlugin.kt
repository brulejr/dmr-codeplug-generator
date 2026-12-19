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

package io.brulejr.plugins.transform.core

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.candidate.CandidateRepeater
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.naming.NameFit
import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.Bands
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.ChannelNameScope
import io.brulejr.pluginapi.transform.TransformContext
import io.brulejr.pluginapi.transform.TransformPlugin

/**
 * The Channels transform (called Names before 0.3.1; its id is unchanged): names repeater channels from
 * templates (ADR-0029), DMR channels from [TEMPLATE], FM channels from [FM_TEMPLATE], then [ABBREVIATIONS],
 * then shortened to the radio's channel-name length. Simplex channels keep their names. A template that comes out empty leaves the channel's name as it was.
 * With [SUFFIX] on for the radio, every channel in a zone then ends in its zone's code ([ZoneCodes], ADR-0052).
 */
class NamesTransformPlugin : TransformPlugin {
    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.2.0",
        kind = PluginKind.TRANSFORM,
        name = "Channels",
        description = "Names repeater channels from a template, abbreviates words, renames channels by pattern, can end each name in its zone's code, and fits names to the radio.",
        parameters = listOf(
            ParameterSpec(
                key = TEMPLATE,
                label = "DMR channel name",
                type = ParameterType.Text(maxLength = 100, pattern = NameTemplate.PATTERN),
                default = "{tg}",
                help = PLACEHOLDER_HELP,
            ),
            ParameterSpec(
                key = FM_TEMPLATE,
                label = "FM channel name",
                type = ParameterType.Text(maxLength = 100, pattern = NameTemplate.PATTERN),
                default = "{name}",
                help = "Placeholders as above; {tg}, {tgnum} and {ts} are empty for FM",
            ),
            ParameterSpec(
                key = ABBREVIATIONS,
                label = "Abbreviations",
                type = ParameterType.Text(maxLength = 1000, pattern = Abbreviations.PATTERN),
                help = "Whole words to shorten, as word=short separated by commas, such as Wide=Wd, Local=Lcl",
            ),
            ParameterSpec(
                key = RULES,
                label = "Channel rules",
                type = ParameterType.Text(maxLength = RenameRules.MAX_LENGTH, lines = RenameRules.LINES),
                help = "One rule per line, as pattern => replacement, run in order on every channel's name, simplex too, " +
                    "before it is fitted to the radio: a regular expression, \$1 for its first group, (?i) to ignore case, " +
                    "# for a comment. Limit a rule to DMR or FM, and to zones whose names match a pattern, before ::, " +
                    "such as FM ^VT :: Parrot => Prt",
            ),
            ParameterSpec(
                key = SUFFIX,
                label = "Zone suffix",
                type = ParameterType.Choice(
                    listOf(
                        ParameterOption(SUFFIX_OFF, "Off"),
                        ParameterOption(SUFFIX_UNIQUE, "On radios that need unique channel names"),
                        ParameterOption(SUFFIX_ALWAYS, "On every radio"),
                    ),
                ),
                default = SUFFIX_OFF,
                help = "Ends every channel name in its zone's code of up to ${ZoneCodes.LENGTH} letters, typically a state's 2 and a place's 3, such as Parrot VTBRK, " +
                    "after the rules and shortened to fit, so names are unique across the codeplug. Radios whose software " +
                    "lists zone members by name, such as the DM-32UV and GD-168 CPS, need unique names",
            ),
            ParameterSpec(
                key = SUFFIX_TARGETS,
                label = "Zone suffix radios",
                type = ParameterType.Text(maxLength = 500, pattern = TARGETS_PATTERN),
                help = "Only these of the recipe's targets, separated by commas, as the Targets tab shows them, such as " +
                    "target-dm32uv-cps/dm32uv, or a target's plugin alone, such as target-dm32uv-cps. Empty for every " +
                    "radio the suffix applies to",
            ),
            ParameterSpec(
                key = ZONE_CODES,
                label = "Zone codes",
                type = ParameterType.Text(maxLength = ZoneCodes.MAX_LENGTH, lines = ZoneCodes.LINES),
                help = "Codes to use in place of the computed ones, one per line as zone name => CODE, such as " +
                    "VT Burke => VTBUR: the zone's name as the Zones transform gives it, ignoring case, and 1 to " +
                    "${ZoneCodes.LENGTH} letters and digits. # for a comment",
            ),
        ),
    )

    override fun check(params: ParameterValues): Map<String, String> = buildMap {
        RenameRules.problem(params.text(RULES), limits = true)?.let { put(RULES, it) }
        ZoneCodes.problem(params.text(ZONE_CODES))?.let { put(ZONE_CODES, it) }
    }

    override fun apply(input: CodeplugIR, params: ParameterValues, ctx: TransformContext): CodeplugIR {
        val digital = NameTemplate(params.text(TEMPLATE) ?: "{tg}")
        val analog = NameTemplate(params.text(FM_TEMPLATE) ?: "{name}")
        val abbreviations = Abbreviations(params.text(ABBREVIATIONS))
        val rules = RenameRules.parse(params.text(RULES), limits = true)
        val run = rules.start(ctx.report, ReportStage.transform(ID), "channel")
        // The names of each channel's zones as this step receives them, for rules limited by zone (ADR-0049).
        val zonesOf: Map<String, List<String>> = buildMap<String, MutableList<String>> {
            input.zones.forEach { zone -> zone.channelIds.forEach { getOrPut(it) { mutableListOf() } += zone.name } }
        }
        val max = ctx.deviceProfile.limits.channelNameLength
        val suffix = suffix(input, params, ctx)
        // A channel in several zones takes its first zone's code.
        val firstZone: Map<String, String> = buildMap { input.zones.forEach { zone -> zone.channelIds.forEach { putIfAbsent(it, zone.id) } } }
        val talkgroups = input.talkgroups.associateBy { it.id }
        var suffixed = 0
        var noZone = 0
        val channels = input.channels.map { channel ->
            val templated = templated(channel, if (channel is DigitalChannel) digital else analog, abbreviations, talkgroups, ctx)
            val base = templated ?: channel.name
            val full = if (rules.isEmpty()) base else run.rename(base) { it.appliesTo(channel is DigitalChannel, zonesOf[channel.id].orEmpty()) }
            val code = suffix?.let { codes -> firstZone[channel.id]?.let(codes::of) }
            if (suffix != null && code == null) noZone++
            // A channel neither the templates nor the rules name keeps its name as it is, unshortened, unless it takes a code.
            if (templated == null && full == channel.name && code == null) return@map channel
            // The code comes last and stays whole: the name is shortened to leave room for it.
            val short = NameFit.shorten(full, if (code == null) max else max?.let { it - 1 - code.length })
            val fitted = if (code == null) short else "$short $code"
            if (code != null) suffixed++
            if (short != full) {
                ctx.report.add(
                    ReportEntry(
                        Severity.INFO,
                        ReportStage.transform(ID),
                        "NAME_SHORTENED",
                        full,
                        "named \"$fitted\", as ${ctx.deviceProfile.name} shows $max characters",
                    ),
                )
            }
            renamed(channel, fitted)
        }
        if (!rules.isEmpty()) run.finish()
        if (suffix != null) reportSuffix(suffixed, noZone, ctx)
        return input.copy(channels = channels)
    }

    /**
     * The zones' codes when the zone suffix applies to this radio, each code worth a word reported; null when it is
     * off, the radio doesn't need unique names in `unique` mode, or names are too short for a code.
     */
    private fun suffix(input: CodeplugIR, params: ParameterValues, ctx: TransformContext): ZoneCodes.Assignment? {
        val on = when (params.choice(SUFFIX) ?: SUFFIX_OFF) {
            SUFFIX_ALWAYS -> true
            SUFFIX_UNIQUE -> ctx.deviceProfile.channelNames == ChannelNameScope.CODEPLUG
            else -> false
        }
        if (!on || !listed(params.text(SUFFIX_TARGETS), ctx.target)) return null
        val max = ctx.deviceProfile.limits.channelNameLength
        if (max != null && max < MIN_SUFFIXED_LENGTH) {
            ctx.report.add(
                ReportEntry(
                    Severity.WARN, ReportStage.transform(ID), "SUFFIX_NO_ROOM", ctx.deviceProfile.name,
                    "shows $max characters, too few for a zone code, so no channel has one",
                ),
            )
            return null
        }
        val assignment = ZoneCodes.assign(input.zones, ZoneCodes.parse(params.text(ZONE_CODES)))
        assignment.codes.forEach { code ->
            val why = when {
                code.pin != null -> "pinned on line ${code.pin.line}"
                code.code != code.firstChoice -> "as \"${code.firstChoice}\" is another zone's"
                else -> return@forEach
            }
            ctx.report.add(ReportEntry(Severity.INFO, ReportStage.transform(ID), "ZONE_CODE", code.zone.name, "zone code \"${code.code}\", $why"))
        }
        assignment.unusedPins.forEach { pin ->
            ctx.report.add(
                ReportEntry(
                    Severity.INFO, ReportStage.transform(ID), "ZONE_CODE_UNUSED", "line ${pin.line}: ${pin.zone} => ${pin.code}",
                    "no zone has this name",
                ),
            )
        }
        return assignment
    }

    /** Whether [target] is among [targets] (`plugin/profile` or `plugin`, by commas); every target when none are given. */
    private fun listed(targets: String?, target: String?): Boolean {
        val wanted = targets.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return true
        if (target == null) return false
        return wanted.any { it == target || it == target.substringBefore('/') }
    }

    private fun reportSuffix(suffixed: Int, noZone: Int, ctx: TransformContext) {
        val stage = ReportStage.transform(ID)
        ctx.report.add(ReportEntry(Severity.INFO, stage, "SUFFIX", ctx.deviceProfile.name, "zone codes added to ${channels(suffixed)}"))
        if (noZone > 0) {
            ctx.report.add(ReportEntry(Severity.WARN, stage, "SUFFIX_NO_ZONE", ctx.deviceProfile.name, "${channels(noZone)} in no zone have no zone code"))
        }
    }

    private fun channels(count: Int) = if (count == 1) "1 channel" else "$count channels"

    /** A repeater channel's name from its template, abbreviated; null for other channels and an empty name. */
    private fun templated(
        channel: Channel,
        template: NameTemplate,
        abbreviations: Abbreviations,
        talkgroups: Map<String, TalkgroupContact>,
        ctx: TransformContext,
    ): String? {
        val repeater = channel.provenance?.candidateId?.let(ctx::candidate) as? CandidateRepeater ?: return null
        val values = buildMap {
            put("name", repeater.name)
            put("city", repeater.city.orEmpty())
            put("callsign", repeater.callsign.orEmpty())
            put("band", Bands.of(channel.rxHz))
            if (channel is DigitalChannel) {
                val talkgroup = channel.txTalkgroupId?.let(talkgroups::get)
                put("mode", "DMR")
                put("tg", talkgroup?.name.orEmpty())
                put("tgnum", talkgroup?.number?.toString().orEmpty())
                put("ts", channel.timeslot.name)
            } else {
                put("mode", "FM")
            }
        }
        return abbreviations.apply(template.render(values)).ifEmpty { null }
    }

    private fun renamed(channel: Channel, name: String): Channel = when (channel) {
        is DigitalChannel -> channel.copy(name = name)
        is AnalogChannel -> channel.copy(name = name)
    }

    companion object {
        const val ID = "transform-names"
        const val TEMPLATE = "template"
        const val FM_TEMPLATE = "fmTemplate"
        const val ABBREVIATIONS = "abbreviations"
        const val RULES = "rules"
        const val SUFFIX = "suffix"
        const val ZONE_CODES = "zoneCodes"
        const val SUFFIX_TARGETS = "suffixTargets"
        const val SUFFIX_OFF = "off"
        const val SUFFIX_UNIQUE = "unique"
        const val SUFFIX_ALWAYS = "always"

        /** Targets by commas, each `plugin` or `plugin/profile` in plugin-id form. */
        private const val TARGET = "[a-z][a-z0-9]*(-[a-z0-9]+)*(/[a-z][a-z0-9]*(-[a-z0-9]+)*)?"
        const val TARGETS_PATTERN = "^\\s*($TARGET(\\s*,\\s*$TARGET)*)?\\s*$"

        /** The shortest names a zone code fits in: 5 characters of name, a space and the code. */
        const val MIN_SUFFIXED_LENGTH = ZoneCodes.LENGTH + 6

        private val PLACEHOLDER_HELP =
            "Placeholders: " + NameTemplate.PLACEHOLDERS.joinToString(" ") { "{$it}" } +
                ". {tg} is the talkgroup's name, {ts} TS1 or TS2, {band} VHF or UHF"
    }
}
