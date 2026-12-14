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

package io.brulejr.plugins.source.nedecn

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.SourceTerms
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.place.Places
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.source.RepeaterStatus
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourceHttpException
import io.brulejr.pluginapi.source.SourcePlugin
import io.brulejr.pluginapi.source.SourceRepeater
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment
import io.brulejr.pluginapi.source.StoragePolicy
import java.net.URI
import java.time.Duration

/**
 * The New England Digital Emergency Communications Network's repeaters (ADR-0040), scraped
 * from nedecn.org: its repeaters index for every repeater, and each repeater's own page for
 * its offset and talkgroup plan. A shared feed, read politely: `robots.txt` first, then one
 * page at a time with a pause between them.
 */
class NedecnPlugin(datafill: NedecnDatafill, private val pause: Pause = Pause.SLEEP) : SourcePlugin {
    private val site = URI(datafill.site)
    private val index = site.resolve(datafill.indexPath)

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.SOURCE,
        name = "NEDECN repeaters",
        description = "New England DMR repeaters of the NEDECN network, with their talkgroup plans, read from nedecn.org's repeater pages.",
        parameters = listOf(
            ParameterSpec(
                key = REGIONS,
                label = "Regions",
                type = ParameterType.Text(maxLength = 500),
                help = "States, separated by commas, such as VT, New Hampshire. Blank keeps every state; only their pages are read",
            ),
            ParameterSpec(
                key = PAUSE,
                label = "Pause between pages",
                type = ParameterType.Integer(min = 1, max = 60),
                default = "2",
                help = "Seconds to wait between two page requests, to go easy on the club's site",
            ),
        ),
        terms = SourceTerms(attribution = "Repeaters from NEDECN", attributionUrl = "https://nedecn.org/"),
    )

    override val storagePolicy = StoragePolicy.PERSIST

    /** Weekly, early on Sunday: the pages change rarely and belong to a club. */
    override val defaultSchedule = "0 30 4 * * SUN"

    override fun fetch(ctx: SourceContext): SourceBatch {
        val robots = robots(ctx)
        require(robots.allows(index.path)) { "nedecn.org's robots.txt does not allow reading ${index.path}, so nothing was fetched" }
        val wait = Duration.ofSeconds(ctx.params.integer(PAUSE) ?: DEFAULT_PAUSE)
        pause.pause(wait)
        val parsed = NedecnParser.index(text(ctx, index), index)
        require(parsed.rows.isNotEmpty()) { "NEDECN's repeaters page lists no repeater this feed could read; has the site changed?" }

        val wanted = ctx.params.text(REGIONS).orEmpty().split(',').map(String::trim).filter(String::isNotEmpty)
            .mapNotNull { Places.region(it, COUNTRY) }.toSet()
        fun kept(state: String?) = wanted.isEmpty() || Places.region(state, COUNTRY) in wanted
        val rows = parsed.rows.filter { kept(it.state) }

        val pages = parsed.pages.filter { (uri, state) -> kept(state) && robots.allows(uri.path) }.mapNotNull { (uri, _) ->
            pause.pause(wait)
            try {
                NedecnParser.page(text(ctx, uri))
            } catch (e: SourceHttpException) {
                null.also { ctx.warn("${uri.path}: ${e.message}; its repeater is kept without its plan") }
            }
        }

        val repeaters = linkedMapOf<String, SourceRepeater>()
        val assignments = mutableListOf<SourceTalkgroupAssignment>()
        val named = linkedMapOf<Pair<String, Int>, SourceTalkgroup>()
        for (row in rows) {
            val page = match(row, rows, pages)
            if (page == null) ctx.warn("${row.callsign} ${mhz(row.rxHz)}: no page of its own was read; kept without a plan")
            val repeater = repeater(row, page, ctx) ?: continue
            if (repeaters.putIfAbsent(repeater.nativeKey, repeater) != null) {
                ctx.warn("${row.callsign} ${mhz(row.rxHz)}: listed twice; the first is kept")
                continue
            }
            val network = repeater.network ?: continue
            page?.plan?.forEach { entry ->
                assignments += SourceTalkgroupAssignment(repeater.nativeKey, network, entry.number, entry.timeslot, entry.kind)
                if (entry.name != null) named.putIfAbsent(network to entry.number, SourceTalkgroup(network, entry.number, entry.name))
            }
        }
        return SourceBatch(repeaters = repeaters.values.toList(), talkgroups = named.values.toList(), assignments = assignments)
    }

    /** The site's rules for us; a missing `robots.txt` (any 4xx) sets none. */
    private fun robots(ctx: SourceContext): RobotsTxt = try {
        RobotsTxt.parse(text(ctx, site.resolve("/robots.txt")), AGENT)
    } catch (e: SourceHttpException) {
        if (e.status != null && e.status in 400..499) RobotsTxt.NONE else throw e
    }

    private fun text(ctx: SourceContext, uri: URI): String =
        ctx.http.get(uri, mapOf("Accept" to "text/html,text/plain;q=0.9")).use { it.body.readAllBytes().toString(Charsets.UTF_8) }

    /** The page for [row]: same callsign and output, or the only page with its callsign. */
    private fun match(row: NedecnRow, rows: List<NedecnRow>, pages: List<NedecnPage>): NedecnPage? {
        val same = pages.filter { it.callsign == row.callsign }
        return same.firstOrNull { it.rxHz != null && kotlin.math.abs(it.rxHz - row.rxHz) < 1_000 }
            ?: same.singleOrNull()?.takeIf { page -> page.rxHz == null && rows.count { it.callsign == row.callsign } == 1 }
    }

    private fun repeater(row: NedecnRow, page: NedecnPage?, ctx: SourceContext): SourceRepeater? {
        val label = "${row.callsign} ${mhz(row.rxHz)}"
        val colorCode = row.colorCode ?: page?.colorCode
            ?: return null.also { ctx.warn("$label: no color code; left out") }
        val offset = page?.offsetHz?.takeIf { it != 0L }
            ?: standardOffset(row.rxHz)?.let { if (row.shift == '-') -it else if (row.shift == '+') it else null }
            ?: return null.also { ctx.warn("$label: neither its page nor the index gives its offset; left out") }
        return try {
            SourceRepeater(
                nativeKey = row.dmrId ?: "${row.callsign}-${row.rxHz}",
                callsign = row.callsign,
                name = listOfNotNull(row.city ?: row.callsign, band(row.rxHz), "DMR").joinToString(" "),
                rxHz = row.rxHz,
                txHz = row.rxHz + offset,
                mode = RepeaterMode.DMR,
                colorCode = colorCode,
                city = row.city,
                // As the index gives it; the pool reads places the same way for every source (ADR-0027).
                region = row.state,
                country = COUNTRY,
                network = Places.network(row.network) ?: NETWORK,
                status = RepeaterStatus.UNKNOWN,
            )
        } catch (e: IllegalArgumentException) {
            null.also { ctx.warn("$label: ${e.message}; left out") }
        }
    }

    companion object {
        const val ID = "source-nedecn"
        const val REGIONS = "regions"
        const val PAUSE = "pause"
        const val AGENT = "dmr-codeplug-generator"
        const val NETWORK = "NEDECN"
        private const val COUNTRY = "US"
        private const val DEFAULT_PAUSE = 2L

        private fun mhz(hz: Long) = "%.4f MHz".format(hz / 1_000_000.0)

        /** The usual repeater offset of a band, for a repeater whose page gives none. */
        fun standardOffset(hz: Long): Long? = when (hz) {
            in 144_000_000L..148_000_000L -> 600_000L
            in 222_000_000L..225_000_000L -> 1_600_000L
            in 420_000_000L..450_000_000L -> 5_000_000L
            in 902_000_000L..928_000_000L -> 25_000_000L
            else -> null
        }

        fun band(hz: Long): String? = when (hz) {
            in 50_000_000L..54_000_000L -> "6m"
            in 144_000_000L..148_000_000L -> "VHF"
            in 222_000_000L..225_000_000L -> "220"
            in 420_000_000L..450_000_000L -> "UHF"
            in 902_000_000L..928_000_000L -> "900"
            else -> null
        }
    }
}
