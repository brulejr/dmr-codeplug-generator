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
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.place.Places
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.transform.TransformContext
import io.brulejr.pluginapi.transform.TransformPlugin

/**
 * Replaces the codeplug's zones with zones grouped by [BY] (ADR-0029). By `site`, repeaters in the same city
 * share a zone named `{region} {city}`, as the owner's codeplugs do; a repeater without a city gets a zone of
 * its own, named after it. Simplex channels go in a zone of their own, except with `one`. Zones come in the
 * order of their first channel, and keep the channels' order; the Order transform sorts them.
 */
class ZonesTransformPlugin : TransformPlugin {
    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.1.0",
        kind = PluginKind.TRANSFORM,
        name = "Zones",
        description = "Groups channels into zones by site, city, region, network or band, or puts them all in one, and renames zones by pattern.",
        parameters = listOf(
            ParameterSpec(
                key = BY,
                label = "Zones by",
                type = ParameterType.Choice(
                    listOf(
                        ParameterOption(SITE, "Site: region and city, such as VT Burke"),
                        ParameterOption(CITY, "City"),
                        ParameterOption(REGION, "Region (state or province)"),
                        ParameterOption(NETWORK, "Network"),
                        ParameterOption(BAND, "Band"),
                        ParameterOption(ONE, "One zone for everything"),
                    ),
                ),
                default = SITE,
            ),
            ParameterSpec(
                key = SIMPLEX_ZONE,
                label = "Simplex zone",
                type = ParameterType.Text(maxLength = 50),
                default = "Simplex",
                help = "The zone simplex channels go in, unless everything is in one zone",
            ),
            ParameterSpec(
                key = RULES,
                label = "Zone rules",
                type = ParameterType.Text(maxLength = RenameRules.MAX_LENGTH, lines = RenameRules.LINES),
                help = "One rule per line, as pattern => replacement, run in order on each zone's name: a regular expression, " +
                    "\$1 for its first group, (?i) to ignore case, # for a comment. Such as ^NH (.*) => \$1, or Mount => Mt",
            ),
        ),
    )

    override fun check(params: ParameterValues): Map<String, String> =
        RenameRules.problem(params.text(RULES), limits = false)?.let { mapOf(RULES to it) }.orEmpty()

    override fun apply(input: CodeplugIR, params: ParameterValues, ctx: TransformContext): CodeplugIR {
        val by = params.choice(BY) ?: SITE
        val simplexZone = params.text(SIMPLEX_ZONE) ?: "Simplex"
        val oneZone = input.zones.firstOrNull()?.name ?: "Channels"
        // Grouped by zone id, not by name: names a pool spells differently ("NJ Alpine", "NJ ALPINE",
        // "Concho, AZ" and "Concho AZ") give the same id, and are one place. The first spelling names it.
        val zones = LinkedHashMap<String, Pair<String, MutableList<String>>>()
        input.channels.forEach { channel ->
            val name = if (by == ONE) oneZone else zoneName(by, channel, ctx, simplexZone)
            zones.getOrPut(StableIds.zone(name)) { name to mutableListOf() }.second += channel.id
        }
        val grouped = zones.map { (id, zone) -> Zone(id, zone.first, zone.second) }
        return input.copy(zones = renamed(grouped, RenameRules.parse(params.text(RULES), limits = false), ctx))
    }

    /**
     * The zones with [rules] applied to their names (ADR-0049). Each keeps its id, so edits still find it; zones
     * renamed alike stay apart, reported, for the device fit to tell apart.
     */
    private fun renamed(zones: List<Zone>, rules: RenameRules, ctx: TransformContext): List<Zone> {
        if (rules.isEmpty()) return zones
        val stage = ReportStage.transform(ID)
        val run = rules.start(ctx.report, stage, "zone")
        val out = zones.map { it.copy(name = run.rename(it.name)) }
        run.finish()
        out.groupBy { it.name }.filterValues { it.size > 1 }.forEach { (name, same) ->
            ctx.report.add(
                ReportEntry(Severity.INFO, stage, "RENAME_ZONE_CLASH", name, "${same.size} zones have this name; they stay separate zones"),
            )
        }
        return out
    }

    private fun zoneName(by: String, channel: Channel, ctx: TransformContext, simplexZone: String): String =
        when (val candidate = channel.provenance?.candidateId?.let(ctx::candidate)) {
            is CandidateSimplex -> simplexZone
            is CandidateRepeater -> repeaterZone(by, candidate, channel)
            null -> OTHER
        }

    private fun repeaterZone(by: String, repeater: CandidateRepeater, channel: Channel): String {
        val region = Places.shortRegion(repeater.region)
        val city = repeater.city?.trim()?.takeIf { it.isNotEmpty() }
        return when (by) {
            CITY -> city ?: repeater.name
            REGION -> region ?: OTHER
            NETWORK -> repeater.network ?: if (repeater.mode == RepeaterMode.FM) "FM" else OTHER
            BAND -> Bands.of(channel.rxHz).ifEmpty { OTHER }
            else -> if (city == null) repeater.name else listOfNotNull(region, city).joinToString(" ")
        }
    }

    companion object {
        const val ID = "transform-zones"
        const val BY = "by"
        const val SIMPLEX_ZONE = "simplexZone"
        const val RULES = "rules"
        const val SITE = "site"
        const val CITY = "city"
        const val REGION = "region"
        const val NETWORK = "network"
        const val BAND = "band"
        const val ONE = "one"
        private const val OTHER = "Other"
    }
}
