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
import io.brulejr.pluginapi.StableIds
import io.brulejr.pluginapi.candidate.CandidateRepeater
import io.brulejr.pluginapi.candidate.CandidateSimplex
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.ScanList
import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.transform.TransformContext
import io.brulejr.pluginapi.transform.TransformPlugin
import java.util.regex.PatternSyntaxException

/**
 * Replaces the codeplug's scan lists (ADR-0029, ADR-0050). The filters choose which channels are scanned: by mode,
 * by the zones they are in, and by their names. The scanned channels are grouped one list per zone (`perZone`,
 * named as the zone), per network, per band, or in one list `All`; with `none` there are no scan lists. Rules then
 * rename the lists, each keeping its id. Each channel scans the first list holding it. Run it after Zones and
 * Channels, whose zones and names the filters read. Lists longer than the radio holds are split by the fit.
 */
class ScanListsTransformPlugin : TransformPlugin {
    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.1.0",
        kind = PluginKind.TRANSFORM,
        name = "Scan lists",
        description = "Gives channels scan lists per zone, network or band, or in one list, leaving channels out by mode, " +
            "zone or name, and renames lists by pattern. Run it after Zones and Channels.",
        parameters = listOf(
            ParameterSpec(
                key = MODE,
                label = "Scan lists",
                type = ParameterType.Choice(
                    listOf(
                        ParameterOption(PER_ZONE, "One per zone"),
                        ParameterOption(NETWORK, "One per network"),
                        ParameterOption(BAND, "One per band"),
                        ParameterOption(ONE, "One list of every scanned channel"),
                        ParameterOption(NONE, "None"),
                    ),
                ),
                default = PER_ZONE,
            ),
            ParameterSpec(
                key = MODES,
                label = "Scan",
                type = ParameterType.Choice(
                    listOf(ParameterOption(ALL, "DMR and FM channels"), ParameterOption(DMR, "DMR channels only"), ParameterOption(FM, "FM channels only")),
                ),
                default = ALL,
            ),
            ParameterSpec(
                key = ZONES,
                label = "Only zones matching",
                type = ParameterType.Text(maxLength = PATTERN_LENGTH),
                help = "A regular expression found in a zone's name, such as ^VT. Only channels in such a zone are scanned, " +
                    "and with one list per zone only those zones get a list. Blank for every zone",
            ),
            ParameterSpec(
                key = INCLUDE,
                label = "Only channels matching",
                type = ParameterType.Text(maxLength = PATTERN_LENGTH),
                help = "A regular expression found in a channel's name; only such channels are scanned. Blank for every channel",
            ),
            ParameterSpec(
                key = EXCLUDE,
                label = "Leave out channels matching",
                type = ParameterType.Text(maxLength = PATTERN_LENGTH),
                help = "A regular expression found in a channel's name; such channels are not scanned, such as (?i)parrot|tac",
            ),
            ParameterSpec(
                key = RULES,
                label = "Scan list rules",
                type = ParameterType.Text(maxLength = RenameRules.MAX_LENGTH, lines = RenameRules.LINES),
                help = "One rule per line, as pattern => replacement, run in order on each scan list's name: a regular " +
                    "expression, \$1 for its first group, (?i) to ignore case, # for a comment. Such as ^NH (.*) => \$1",
            ),
        ),
    )

    override fun check(params: ParameterValues): Map<String, String> {
        val problems = LinkedHashMap<String, String>()
        listOf(ZONES, INCLUDE, EXCLUDE).forEach { key -> patternProblem(params.text(key))?.let { problems[key] = it } }
        RenameRules.problem(params.text(RULES), limits = false)?.let { problems[RULES] = it }
        return problems
    }

    override fun apply(input: CodeplugIR, params: ParameterValues, ctx: TransformContext): CodeplugIR {
        val mode = params.choice(MODE) ?: PER_ZONE
        if (mode == NONE) return input.copy(scanLists = emptyList(), channels = input.channels.map { scanning(it, null) })
        val stage = ReportStage.transform(ID)
        val zonePattern = pattern(params.text(ZONES))
        val scanned = scanned(input, params, zonePattern, ctx, stage)

        // Grouped by list id, the first name for an id naming the list, as the Zones transform groups zones.
        val groups = LinkedHashMap<String, Pair<String, MutableList<String>>>()
        fun add(name: String, channelId: String) {
            groups.getOrPut(StableIds.scanList(name)) { name to mutableListOf() }.second += channelId
        }
        if (mode == PER_ZONE) {
            // A zone whose id another zone already gave keeps no list of its own, as before.
            val taken = HashSet<String>()
            input.zones.filter { zonePattern == null || zonePattern.containsMatchIn(it.name) }.forEach { zone ->
                val channelIds = zone.channelIds.filter { it in scanned }
                if (channelIds.isNotEmpty() && taken.add(StableIds.scanList(zone.name))) channelIds.forEach { add(zone.name, it) }
            }
        } else {
            input.channels.filter { it.id in scanned }.forEach { add(groupName(mode, it, ctx), it.id) }
        }
        val lists = renamed(groups.map { (id, list) -> ScanList(id, list.first, list.second) }, RenameRules.parse(params.text(RULES), limits = false), ctx, stage)

        val listOf = HashMap<String, String>()
        lists.forEach { list -> list.channelIds.forEach { listOf.putIfAbsent(it, list.id) } }
        return input.copy(scanLists = lists, channels = input.channels.map { scanning(it, listOf[it.id]) })
    }

    /** The ids of the channels the filters let through, reporting how many they left out. */
    private fun scanned(input: CodeplugIR, params: ParameterValues, zonePattern: Regex?, ctx: TransformContext, stage: String): Set<String> {
        val modes = params.choice(MODES) ?: ALL
        val include = pattern(params.text(INCLUDE))
        val exclude = pattern(params.text(EXCLUDE))
        val filtered = modes != ALL || zonePattern != null || include != null || exclude != null
        if (!filtered) return input.channels.mapTo(HashSet()) { it.id }

        val zonesOf = HashMap<String, MutableList<String>>()
        input.zones.forEach { zone -> zone.channelIds.forEach { zonesOf.getOrPut(it) { mutableListOf() } += zone.name } }
        val scanned = input.channels.filter { channel ->
            (modes == ALL || (modes == DMR) == (channel is DigitalChannel)) &&
                (zonePattern == null || zonesOf[channel.id].orEmpty().any(zonePattern::containsMatchIn)) &&
                (include == null || include.containsMatchIn(channel.name)) &&
                (exclude == null || !exclude.containsMatchIn(channel.name))
        }.mapTo(LinkedHashSet()) { it.id }

        val left = input.channels.size - scanned.size
        if (left > 0) {
            ctx.report.add(ReportEntry(Severity.INFO, stage, "SCAN_LIST_FILTERED", plural(left, "channel"), "left out of scan lists by the filters"))
        }
        if (scanned.isEmpty() && input.channels.isNotEmpty()) {
            ctx.report.add(ReportEntry(Severity.WARN, stage, "SCAN_LIST_NONE", "scan lists", "the filters leave no channel to scan"))
        }
        return scanned
    }

    /**
     * The list [channel] goes in for [mode], named as the Zones transform names its network and band zones: simplex
     * channels in `Simplex`.
     */
    private fun groupName(mode: String, channel: Channel, ctx: TransformContext): String {
        if (mode == ONE) return ONE_LIST
        return when (val candidate = channel.provenance?.candidateId?.let(ctx::candidate)) {
            is CandidateSimplex -> SIMPLEX_LIST
            is CandidateRepeater -> if (mode == BAND) Groups.band(channel.rxHz) else Groups.network(candidate)
            null -> Groups.OTHER
        }
    }

    /** The lists with [rules] applied to their names (ADR-0050), each keeping its id; lists renamed alike stay apart. */
    private fun renamed(lists: List<ScanList>, rules: RenameRules, ctx: TransformContext, stage: String): List<ScanList> {
        if (rules.isEmpty()) return lists
        val run = rules.start(ctx.report, stage, "scan list")
        val out = lists.map { it.copy(name = run.rename(it.name)) }
        run.finish()
        out.groupBy { it.name }.filterValues { it.size > 1 }.forEach { (name, same) ->
            ctx.report.add(
                ReportEntry(Severity.INFO, stage, "RENAME_SCAN_LIST_CLASH", name, "${same.size} scan lists have this name; they stay separate lists"),
            )
        }
        return out
    }

    private fun scanning(channel: Channel, scanListId: String?): Channel = when (channel) {
        is DigitalChannel -> channel.copy(scanListId = scanListId)
        is AnalogChannel -> channel.copy(scanListId = scanListId)
    }

    private fun plural(count: Int, noun: String) = "$count ${if (count == 1) noun else "${noun}s"}"

    companion object {
        const val ID = "transform-scan-lists"
        const val MODE = "mode"
        const val MODES = "modes"
        const val ZONES = "zones"
        const val INCLUDE = "include"
        const val EXCLUDE = "exclude"
        const val RULES = "rules"
        const val PER_ZONE = "perZone"
        const val NETWORK = "network"
        const val BAND = "band"
        const val ONE = "one"
        const val NONE = "none"
        const val ALL = "all"
        const val DMR = "dmr"
        const val FM = "fm"
        const val ONE_LIST = "All"
        const val SIMPLEX_LIST = "Simplex"
        private const val PATTERN_LENGTH = 200

        private fun pattern(text: String?): Regex? = text?.trim()?.takeIf { it.isNotEmpty() }?.let(::Regex)

        private fun patternProblem(text: String?): String? = try {
            pattern(text)
            null
        } catch (e: PatternSyntaxException) {
            "is not a valid pattern: ${e.description}"
        }
    }
}
