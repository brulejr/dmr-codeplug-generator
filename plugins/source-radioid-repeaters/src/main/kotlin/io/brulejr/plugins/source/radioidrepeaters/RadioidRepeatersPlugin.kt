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

package io.brulejr.plugins.source.radioidrepeaters

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.SourceTerms
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.place.Places
import io.brulejr.pluginapi.radio.DmrLimits
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.source.RepeaterStatus
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourcePlugin
import io.brulejr.pluginapi.source.SourceRepeater
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment
import io.brulejr.pluginapi.source.StoragePolicy
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.net.URI

/**
 * RadioID's list of DMR repeaters, `rptrs.json` (ADR-0026): a shared feed, kept to the
 * countries and regions in its settings. Each repeater's `talkgroups` (its static plan)
 * become its talkgroup plan on its own network; on BrandMeister they join the talkgroups
 * the BrandMeister feed names.
 */
class RadioidRepeatersPlugin(datafill: RadioidRepeatersDatafill) : SourcePlugin {
    private val url = URI(datafill.url)
    private val json = JsonMapper.builder().build()

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.SOURCE,
        name = "RadioID repeaters",
        description = "DMR repeaters registered with RadioID.net, with their static talkgroups.",
        parameters = listOf(
            ParameterSpec(
                key = COUNTRIES,
                label = "Countries",
                type = ParameterType.Text(maxLength = 500),
                default = "United States",
                help = "Country codes or names, separated by commas, such as US, Canada. Blank keeps every country",
            ),
            ParameterSpec(
                key = REGIONS,
                label = "Regions",
                type = ParameterType.Text(maxLength = 500),
                help = "States or provinces, separated by commas, such as VT, New Hampshire. Blank keeps every region",
            ),
        ),
        terms = SourceTerms(attribution = "Repeaters from RadioID.net", attributionUrl = "https://radioid.net/"),
    )

    override val storagePolicy = StoragePolicy.PERSIST

    override fun fetch(ctx: SourceContext): SourceBatch {
        val root = ctx.http.get(url, mapOf("Accept" to "application/json")).use { response ->
            try {
                json.readTree(response.body)
            } catch (e: JacksonException) {
                throw IllegalArgumentException("RadioID's repeater list is not JSON: ${e.originalMessage}")
            }
        }
        val list = root.get("rptrs")
        require(list != null && list.isArray) { "RadioID's repeater list has no rptrs array; has its format changed?" }

        // Both sides normalized (ADR-0027), so US, USA and United States all match.
        val countries = list(ctx.params.text(COUNTRIES)).mapNotNull { Places.country(it) }.toSet()
        val regions = list(ctx.params.text(REGIONS))
        val repeaters = mutableListOf<SourceRepeater>()
        val assignments = mutableListOf<SourceTalkgroupAssignment>()
        val named = linkedMapOf<Pair<String, Int>, SourceTalkgroup>()
        for (node in list) {
            val country = Places.country(node.text("country"))
            if (countries.isNotEmpty() && country !in countries) continue
            val region = Places.region(node.text("state"), country)
            if (regions.isNotEmpty() && regions.none { Places.region(it, country) == region }) continue
            val repeater = repeater(node, country, ctx) ?: continue
            repeaters += repeater
            plan(node, repeater, ctx).forEach { (assignment, name) ->
                assignments += assignment
                if (name != null) named.putIfAbsent(assignment.network to assignment.talkgroupNumber, SourceTalkgroup(assignment.network, assignment.talkgroupNumber, name))
            }
        }
        require(list.isEmpty || repeaters.isNotEmpty() || countries.isNotEmpty() || regions.isNotEmpty()) {
            "RadioID's repeater list has no repeater this feed could read"
        }
        return SourceBatch(repeaters = repeaters, talkgroups = named.values.toList(), assignments = assignments)
    }

    private fun repeater(node: JsonNode, country: String?, ctx: SourceContext): SourceRepeater? {
        val id = node.text("id") ?: return null.also { ctx.warn("a repeater without an id was left out") }
        val callsign = node.text("callsign")?.uppercase()
        val label = "repeater $id${callsign?.let { " ($it)" } ?: ""}"
        val rxHz = hz(node.text("frequency"))
        if (rxHz == null || rxHz <= 0) return null.also { ctx.warn("$label: '${node.text("frequency")}' is not a frequency; left out") }
        val txHz = txHz(rxHz, node.text("offset"))
            ?: return null.also { ctx.warn("$label: '${node.text("offset")}' is not an offset; left out") }
        // A DMR repeater needs its color code (ADR-0008).
        val colorCode = node.get("color_code")?.takeIf { it.isNumber }?.asInt()
        if (colorCode == null || colorCode !in DmrLimits.COLOR_CODES) {
            return null.also { ctx.warn("$label: color code ${node.get("color_code")} is not 0 to 15; left out") }
        }
        val city = node.text("city")?.take(MAX_TEXT)
        // Some entries hold a description here; a network name is short.
        val network = node.text("ipsc_network")?.let { text ->
            if (text.length <= MAX_NETWORK) text else null.also { ctx.warn("$label: '${text.take(40)}…' is not a network name; stored without one") }
        }
        return try {
            SourceRepeater(
                nativeKey = id,
                callsign = callsign,
                name = listOfNotNull(city ?: callsign, band(rxHz), "DMR").joinToString(" ").take(MAX_TEXT),
                rxHz = rxHz,
                txHz = txHz,
                mode = RepeaterMode.DMR,
                colorCode = colorCode,
                city = city,
                region = node.text("state")?.take(MAX_TEXT),
                country = country?.takeIf { Places.isCountryCode(it) },
                network = network,
                status = if (node.text("status").equals("ACTIVE", ignoreCase = true)) RepeaterStatus.ON_AIR else RepeaterStatus.UNKNOWN,
            )
        } catch (e: IllegalArgumentException) {
            ctx.warn("$label: ${e.message?.substringAfter(": ")}; left out")
            null
        }
    }

    /**
     * The repeater's static talkgroups, on its own network: none when it has no network.
     * Names come from the BrandMeister feed on BrandMeister, and from RadioID elsewhere.
     */
    private fun plan(node: JsonNode, repeater: SourceRepeater, ctx: SourceContext): List<Pair<SourceTalkgroupAssignment, String?>> {
        val network = Places.network(repeater.network) ?: return emptyList()
        val entries = node.get("talkgroups")?.takeIf { it.isArray } ?: return emptyList()
        return entries.mapNotNull { entry ->
            val number = entry.get("talkgroup")?.takeIf { it.isNumber }?.asLong()
            val timeslot = when (entry.get("timeslot")?.asInt()) {
                1 -> Timeslot.TS1
                2 -> Timeslot.TS2
                else -> null
            }
            if (number == null || number !in DmrLimits.DMR_IDS.first.toLong()..DmrLimits.DMR_IDS.last.toLong() || timeslot == null) {
                ctx.warn("repeater ${repeater.nativeKey}: talkgroup entry $entry is not a talkgroup on timeslot 1 or 2; left out")
                return@mapNotNull null
            }
            val name = if (network == BRANDMEISTER) null else entry.text("description")?.take(MAX_NAME)
            SourceTalkgroupAssignment(repeater.nativeKey, network, number.toInt(), timeslot) to name
        }.distinctBy { it.first }
    }

    private fun JsonNode.text(field: String): String? =
        get(field)?.takeIf { !it.isNull }?.asString()?.trim()?.ifEmpty { null }

    companion object {
        const val ID = "source-radioid-repeaters"
        const val COUNTRIES = "countries"
        const val REGIONS = "regions"
        private const val BRANDMEISTER = "BrandMeister"
        private const val MAX_NAME = 200
        private const val MAX_TEXT = 200
        private const val MAX_NETWORK = 40
        private val MHZ = BigDecimal(1_000_000)
        private val OFFSET = Regex("""^([+-]?)\s*(\d*(?:[.,]\d+)?)\s*(mhz|khz)?$""", RegexOption.IGNORE_CASE)

        private fun list(text: String?): List<String> = text.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty)

        /** `440.58750` (MHz) in Hz. */
        fun hz(mhz: String?): Long? = mhz?.replace(',', '.')?.toBigDecimalOrNull()?.multiply(MHZ)?.toLong()

        /**
         * The radio's transmit frequency: the output plus RadioID's offset (`+5.000`, `-0.600`,
         * `-7.6`, `+600khz`). A value too large for an offset is the input frequency itself.
         */
        fun txHz(rxHz: Long, offset: String?): Long? {
            val match = OFFSET.matchEntire(offset?.trim().orEmpty()) ?: return null
            val (sign, digits, unit) = match.destructured
            if (digits.isEmpty()) return null
            val value = digits.replace(',', '.').let { if (it.startsWith('.')) "0$it" else it }.toBigDecimal()
            val hz = value.multiply(if (unit.equals("khz", ignoreCase = true)) BigDecimal(1_000) else MHZ).toLong()
            return when {
                hz > MAX_OFFSET_HZ && sign.isEmpty() -> hz
                hz > MAX_OFFSET_HZ -> null
                sign == "-" -> rxHz - hz
                else -> rxHz + hz
            }
        }

        private const val MAX_OFFSET_HZ = 50_000_000L

        /** The amateur band a frequency is in, by its usual name. */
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
