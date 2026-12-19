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

package io.brulejr.generation

import io.brulejr.catalog.normalizeField
import io.brulejr.catalog.parseMhz
import io.brulejr.pluginapi.place.Places
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.DmrLimits
import io.brulejr.pluginapi.radio.Power
import io.brulejr.recipe.AddedChannel
import io.brulejr.recipe.LayoutScanList
import io.brulejr.recipe.LayoutZone
import java.math.BigDecimal

// The channel fields, added channels and zone layout a codeplug edit can set (ADR-0045), and how they are checked.

/** Channel fields an edit can set, in the editor's order. */
val CHANNEL_EDITABLE: List<String> = listOf("name", "power", "bandwidth", "scanList")

/** The fields an edit can clear with a null value. */
val CHANNEL_CLEARABLE: Set<String> = setOf("scanList")

/** The longest channel or scan list name an edit takes; a radio's fit shortens it further. */
const val EDIT_NAME_LENGTH = 32

/**
 * [value] for [field] in its stored form, or the reason it is refused: a message completing
 * "<field> ...", as the API's `errors` show it.
 */
fun checkChannelField(field: String, value: String?): Result<String?> {
    if (field !in CHANNEL_EDITABLE) return Result.failure(IllegalArgumentException("is not a channel field an edit can set"))
    if (value == null) {
        return if (field in CHANNEL_CLEARABLE) Result.success(null) else Result.failure(IllegalArgumentException("cannot be cleared"))
    }
    val text = value.trim().replace(Regex("\\s+"), " ")
    fun refuse(message: String) = Result.failure<String?>(IllegalArgumentException(message))
    return when (field) {
        "name", "scanList" -> when {
            text.isEmpty() -> refuse("is required")
            text.length > EDIT_NAME_LENGTH -> refuse("is at most $EDIT_NAME_LENGTH characters")
            else -> Result.success(text)
        }
        "power" -> Power.entries.firstOrNull { it.name.equals(text, ignoreCase = true) }?.let { Result.success(it.name.lowercase()) }
            ?: refuse("is one of ${Power.entries.joinToString { it.name.lowercase() }}")
        else -> Bandwidth.entries.firstOrNull { it.name.equals(text, ignoreCase = true) }?.let { Result.success(it.name.lowercase()) }
            ?: refuse("is one of ${Bandwidth.entries.joinToString { it.name.lowercase() }}")
    }
}

/**
 * The most zones an edited layout holds: a guard against absurd input only, well above what the
 * transforms make of a large pool (one zone per site). Each radio's fit applies its own limit.
 */
const val EDIT_MAX_ZONES = 5_000

/** The longest zone or channel id an edit names. */
const val EDIT_MAX_ID = 100

/**
 * Why a zone layout is refused, as messages keyed like the API's `errors`; empty when it is not.
 * Names are trimmed, required, at most [EDIT_NAME_LENGTH] characters and unique ignoring case; ids
 * are required and unique. Channel ids are not checked against the codeplug: a gone one leaves the
 * layout silently, and comes back with its channel.
 */
fun checkLayout(zones: List<LayoutZone>, unzoned: List<String>): Map<String, String> {
    val errors = linkedMapOf<String, String>()
    if (zones.size > EDIT_MAX_ZONES) errors["zones"] = "are at most $EDIT_MAX_ZONES"
    val ids = zones.map { it.id }
    if (ids.any { it.isBlank() || it.length > EDIT_MAX_ID }) errors["zones.id"] = "is required, at most $EDIT_MAX_ID characters"
    else if (ids.toSet().size != ids.size) errors["zones.id"] = "must differ from zone to zone"
    val names = zones.map { it.name.trim() }
    when {
        names.any { it.isEmpty() } -> errors["zones.name"] = "is required"
        names.any { it.length > EDIT_NAME_LENGTH } -> errors["zones.name"] = "is at most $EDIT_NAME_LENGTH characters"
        names.map { it.lowercase() }.toSet().size != names.size ->
            errors["zones.name"] = "must differ from zone to zone: ${names.groupBy { it.lowercase() }.values.first { it.size > 1 }.first()}"
    }
    if ((zones.flatMap { it.channelIds } + unzoned).any { it.isBlank() || it.length > EDIT_MAX_ID }) {
        errors["zones.channelIds"] = "are channel ids, at most $EDIT_MAX_ID characters"
    }
    return errors
}

/** The most lists an edited scan list layout holds: a guard only, as radios hold 250 at most (ADR-0050). */
const val EDIT_MAX_SCAN_LISTS = 1_000

/**
 * Why a scan list layout is refused (ADR-0050), as messages keyed like the API's `errors`; empty when it is not. The
 * rules are the zone layout's ([checkLayout]): names trimmed, required, at most [EDIT_NAME_LENGTH] characters and
 * unique ignoring case; ids required and unique; channel ids not checked against the codeplug.
 */
fun checkScanLayout(lists: List<LayoutScanList>, unscanned: List<String>): Map<String, String> {
    val errors = linkedMapOf<String, String>()
    if (lists.size > EDIT_MAX_SCAN_LISTS) errors["scanLists"] = "are at most $EDIT_MAX_SCAN_LISTS"
    val ids = lists.map { it.id }
    if (ids.any { it.isBlank() || it.length > EDIT_MAX_ID }) errors["scanLists.id"] = "is required, at most $EDIT_MAX_ID characters"
    else if (ids.toSet().size != ids.size) errors["scanLists.id"] = "must differ from list to list"
    val names = lists.map { it.name.trim() }
    when {
        names.any { it.isEmpty() } -> errors["scanLists.name"] = "is required"
        names.any { it.length > EDIT_NAME_LENGTH } -> errors["scanLists.name"] = "is at most $EDIT_NAME_LENGTH characters"
        names.map { it.lowercase() }.toSet().size != names.size ->
            errors["scanLists.name"] = "must differ from list to list: ${names.groupBy { it.lowercase() }.values.first { it.size > 1 }.first()}"
    }
    if ((lists.flatMap { it.channelIds } + unscanned).any { it.isBlank() || it.length > EDIT_MAX_ID }) {
        errors["scanLists.channelIds"] = "are channel ids, at most $EDIT_MAX_ID characters"
    }
    return errors
}

/** An added channel's fields, in the editor's order (ADR-0045); `kind` is `fm` or `dmr`. */
val ADDED_FIELDS: List<String> = listOf(
    "kind", "name", "rxMhz", "txMhz", "power", "scanList", "bandwidth", "rxTone", "txTone", "colorCode", "timeslot", "network", "talkgroup",
)

/** The fields only an FM added channel has. */
val ADDED_FM_FIELDS: Set<String> = setOf("bandwidth", "rxTone", "txTone")

/** The fields only a DMR added channel has. */
val ADDED_DMR_FIELDS: Set<String> = setOf("colorCode", "timeslot", "network", "talkgroup")

/**
 * An added channel's [input] checked as the pool checks a hand-added record (ADR-0022, decision 9),
 * in its stored form, or the reasons it is refused keyed by field. Blank is no value; the transmit
 * frequency defaults to the receive one, power to high and FM bandwidth to wide. The talkgroup is
 * checked here only as a number; the service checks the viewer can see it.
 */
fun checkAddedChannel(input: Map<String, String?>): Result<Map<String, String?>> {
    val errors = linkedMapOf<String, String>()
    val values = linkedMapOf<String, String?>()
    val text = input.mapValues { (_, v) -> v?.trim()?.replace(Regex("\\s+"), " ")?.ifEmpty { null } }
    input.keys.filterNot { it in ADDED_FIELDS }.forEach { errors[it] = "is not a field of an added channel" }
    val kind = text["kind"]?.lowercase()
    if (kind != AddedChannel.FM && kind != AddedChannel.DMR) {
        errors["kind"] = "is fm or dmr"
        return Result.failure(CodeplugEditException(errors))
    }
    values["kind"] = kind
    val other = if (kind == AddedChannel.FM) ADDED_DMR_FIELDS else ADDED_FM_FIELDS
    other.filter { text[it] != null }.forEach { errors[it] = "is not a field of ${kind.uppercase()} channels" }
    fun read(field: String, check: (String) -> String?) {
        val value = text[field] ?: return
        try {
            values[field] = check(value)
        } catch (e: IllegalArgumentException) {
            errors[field] = e.message ?: "is not valid"
        }
    }
    fun name(field: String, required: Boolean) {
        if (required && text[field] == null) errors[field] = "is required"
        read(field) { require(it.length <= EDIT_NAME_LENGTH) { "is at most $EDIT_NAME_LENGTH characters" }; it }
    }
    name("name", required = true)
    if (text["rxMhz"] == null) errors["rxMhz"] = "is required"
    read("rxMhz") { mhz(parseMhz(it)) }
    if (text["txMhz"] == null) values["txMhz"] = values["rxMhz"] else read("txMhz") { mhz(parseMhz(it)) }
    values["power"] = Power.HIGH.name.lowercase()
    read("power") { checkChannelField("power", it).getOrThrow() }
    name("scanList", required = false)
    if (kind == AddedChannel.FM) {
        values["bandwidth"] = Bandwidth.WIDE.name.lowercase()
        read("bandwidth") { checkChannelField("bandwidth", it).getOrThrow() }
        read("rxTone") { normalizeField("rxTone", it) }
        read("txTone") { normalizeField("txTone", it) }
    } else {
        listOf("colorCode", "timeslot", "network", "talkgroup").filter { text[it] == null }.forEach { errors[it] = "is required" }
        read("colorCode") { normalizeField("colorCode", it) }
        read("timeslot") { it.removePrefix("TS").removePrefix("ts").also { slot -> require(slot == "1" || slot == "2") { "is 1 or 2" } } }
        read("network") { require(it.length <= 100) { "is at most 100 characters" }; Places.network(it) ?: it }
        read("talkgroup") {
            (it.toIntOrNull()?.takeIf { n -> n in DmrLimits.DMR_IDS } ?: throw IllegalArgumentException("is a number from 1 to 16777215")).toString()
        }
    }
    return if (errors.isEmpty()) Result.success(values) else Result.failure(CodeplugEditException(errors))
}

/** Hertz as an added channel stores them: plain megahertz, such as `448.575`. */
fun mhz(hz: Long): String = BigDecimal(hz).movePointLeft(6).stripTrailingZeros().toPlainString()

/** The most channels a layer adds by hand: a guard against absurd input only. */
const val EDIT_MAX_ADDED = 1_000
