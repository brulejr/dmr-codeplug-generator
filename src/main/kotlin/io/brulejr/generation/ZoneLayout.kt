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

import io.brulejr.pluginapi.StableIds
import io.brulejr.recipe.LayoutZone

/**
 * A layer's zones as they apply to a codeplug (ADR-0045): the edited layout, or the transforms'
 * zones when the layer has none, over the codeplug's channels.
 *
 * @property zones each zone's channels in order; channels gone from the codeplug are left out
 * @property unzoned the channels in no zone, in order
 * @property added the channels the edited layout did not place (new to the pool), by id, with the
 *   name of the zone they were put in
 */
data class ZoneLayout(
    val zones: List<LayoutZone>,
    val unzoned: List<String>,
    val added: Map<String, String> = emptyMap(),
) {
    /** Every channel id, zone by zone and then those in no zone, each once. */
    fun order(): List<String> = (zones.flatMap { it.channelIds } + unzoned).distinct()

    /** Each channel's first zone, worked out once: the editor asks for every channel. */
    private val firstZone: Map<String, String> by lazy {
        buildMap { zones.forEach { zone -> zone.channelIds.forEach { putIfAbsent(it, zone.id) } } }
    }

    /** The id of the first zone holding [channelId]; null for none. */
    fun zoneOf(channelId: String): String? = firstZone[channelId]

    // The editor's changes to a layout (ADR-0045). Each refuses an unknown zone or channel with a
    // [CodeplugEditException]; names are checked when the layout is saved ([checkLayout]).

    /** Zone [zoneId] named [name]. */
    fun renamed(zoneId: String, name: String): ZoneLayout = withZone(zoneId) { it.copy(name = name.trim()) }

    /** A new, empty zone named [name] at the end, with an id made from the name. */
    fun withZone(name: String): ZoneLayout {
        val base = StableIds.zone(name.trim())
        val taken = zones.map { it.id }.toSet()
        val id = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
        return copy(zones = zones + LayoutZone(id, name.trim(), emptyList()))
    }

    /** Without zone [zoneId]; its channels in no other zone go to no zone. */
    fun withoutZone(zoneId: String): ZoneLayout {
        val zone = zone(zoneId)
        val left = zones.filterNot { it.id == zoneId }
        val stillZoned = left.flatMap { it.channelIds }.toSet()
        return copy(zones = left, unzoned = unzoned + zone.channelIds.filterNot { it in stillZoned || it in unzoned })
    }

    /** Zone [zoneId] moved [delta] places (up for negative), kept within the list. */
    fun zoneMoved(zoneId: String, delta: Int): ZoneLayout {
        val from = zones.indexOf(zone(zoneId))
        return copy(zones = moved(zones, from, delta))
    }

    /**
     * Channel [channelId] taken out of zone [fromZone] (or out of no zone, for null) and put at the
     * end of zone [toZone] (or in no zone, for null). Its other zones keep it.
     */
    fun channelMoved(channelId: String, fromZone: String?, toZone: String?): ZoneLayout {
        if (fromZone == toZone) return this
        if (fromZone == null && channelId !in unzoned) throw CodeplugEditException(mapOf("channel" to "is not in no zone"))
        if (fromZone != null && channelId !in zone(fromZone).channelIds) throw CodeplugEditException(mapOf("channel" to "is not in that zone"))
        if (toZone != null) zone(toZone)
        var zones = zones.map { if (it.id == fromZone) it.copy(channelIds = it.channelIds - channelId) else it }
        zones = zones.map { if (it.id == toZone && channelId !in it.channelIds) it.copy(channelIds = it.channelIds + channelId) else it }
        var unzoned = if (fromZone == null) unzoned - channelId else unzoned
        if (toZone == null && channelId !in unzoned) unzoned = unzoned + channelId
        return copy(zones = zones, unzoned = unzoned)
    }

    /** Channel [channelId] moved [delta] places within zone [zoneId], kept within the zone. */
    fun channelMovedWithin(zoneId: String, channelId: String, delta: Int): ZoneLayout = withZone(zoneId) {
        val from = it.channelIds.indexOf(channelId)
        if (from < 0) throw CodeplugEditException(mapOf("channel" to "is not in that zone"))
        it.copy(channelIds = moved(it.channelIds, from, delta))
    }

    // Undoing part of a layout against [original], the transforms' zones (ADR-0045).

    /** Zone [zoneId] with the transforms' name again. */
    fun nameUndone(zoneId: String, original: ZoneLayout): ZoneLayout = renamed(zoneId, original.zoneFrom(zoneId).name)

    /**
     * Zone [zoneId] with the transforms' channels again: those it gained leave it (to their own
     * zone, or to no zone, when in no other), and those it lost come back from where they went.
     */
    fun channelsUndone(zoneId: String, original: ZoneLayout): ZoneLayout {
        val restored = original.zoneFrom(zoneId).channelIds
        val gained = zone(zoneId).channelIds - restored.toSet()
        val originally = original.zones.associate { it.id to it.channelIds.toSet() }
        var zones = zones.map { z ->
            if (z.id == zoneId) z.copy(channelIds = restored)
            else z.copy(channelIds = z.channelIds.filterNot { it in restored && it !in originally[z.id].orEmpty() })
        }
        var unzoned = unzoned - restored.toSet()
        gained.filter { id -> zones.none { id in it.channelIds } }.forEach { id ->
            val home = original.zoneOf(id)?.takeIf { home -> home != zoneId && zones.any { it.id == home } }
            if (home == null) unzoned = unzoned + id
            else zones = zones.map { if (it.id == home) it.copy(channelIds = it.channelIds + id) else it }
        }
        return copy(zones = zones, unzoned = unzoned)
    }

    /** Channel [channelId] moved from its first zone back to the transforms' first zone for it. */
    fun zoneUndone(channelId: String, original: ZoneLayout): ZoneLayout {
        val home = original.zoneOf(channelId)
        if (home != null && zones.none { it.id == home }) throw CodeplugEditException(mapOf("zone" to "the channel came in was removed"))
        return channelMoved(channelId, zoneOf(channelId), home)
    }

    private fun zoneFrom(zoneId: String): LayoutZone =
        zones.firstOrNull { it.id == zoneId } ?: throw CodeplugEditException(mapOf("zone" to "was added by hand, so has nothing to go back to"))

    private fun zone(zoneId: String): LayoutZone =
        zones.firstOrNull { it.id == zoneId } ?: throw CodeplugEditException(mapOf("zone" to "is not a zone of this codeplug"))

    private fun withZone(zoneId: String, change: (LayoutZone) -> LayoutZone): ZoneLayout {
        val zone = zone(zoneId)
        return copy(zones = zones.map { if (it.id == zone.id) change(it) else it })
    }

    private fun <T> moved(list: List<T>, from: Int, delta: Int): List<T> {
        val to = (from + delta).coerceIn(0, list.size - 1)
        if (to == from) return list
        return list.toMutableList().apply { add(to, removeAt(from)) }
    }
}
