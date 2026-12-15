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

import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.recipe.LayoutZone

// The channel fields and zone layout a codeplug edit can set (ADR-0045), and how they are checked.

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
