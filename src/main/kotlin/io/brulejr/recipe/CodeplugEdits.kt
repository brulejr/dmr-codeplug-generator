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

package io.brulejr.recipe

/**
 * One layer of a recipe's hand edits to its codeplug (ADR-0045), keyed by the codeplug's stable
 * ids, stored as `recipe_codeplug_edit.edits`. Values are text, as the editor and the API take them.
 *
 * @property v the document's version
 * @property channels per channel id, its edited fields; a null value clears the field
 * @property hidden the ids of the channels this layer leaves out, in no particular order
 * @property zones the whole zone layout, zones and their channels in order; null when the layer
 *   keeps the transforms' zones
 * @property unzoned with [zones], the channels the layout puts in no zone, in order, so they are
 *   not taken for channels new to the pool
 * @property scanLists the whole scan list layout (ADR-0050), lists and their channels in order; null when the layer
 *   keeps the scan lists the transforms and the channels' scan list edits give
 * @property unscanned with [scanLists], the channels the layout puts in no scan list, so they are not taken for
 *   channels new to the pool
 * @property added the channels that exist only in this recipe, in the order they were added
 * @property settings a radio layer's radio-only settings per channel id (ADR-0047): key to value
 * @property zoneSettings a radio layer's radio-only settings per zone id, the fitted zone's
 * @property radioSettings a radio layer's radio-only settings for all its channels
 */
data class CodeplugEdits(
    val v: Int = VERSION,
    val channels: Map<String, Map<String, String?>> = emptyMap(),
    val hidden: Set<String> = emptySet(),
    val zones: List<LayoutZone>? = null,
    val unzoned: List<String> = emptyList(),
    val scanLists: List<LayoutScanList>? = null,
    val unscanned: List<String> = emptyList(),
    val added: List<AddedChannel> = emptyList(),
    val settings: Map<String, Map<String, String?>> = emptyMap(),
    val zoneSettings: Map<String, Map<String, String?>> = emptyMap(),
    val radioSettings: Map<String, String?> = emptyMap(),
) {
    fun isEmpty(): Boolean = channels.isEmpty() && hidden.isEmpty() && zones == null && scanLists == null && added.isEmpty() &&
        settings.isEmpty() && zoneSettings.isEmpty() && radioSettings.isEmpty()

    /** Whether this layer sets any radio-only setting, at any level. */
    fun hasSettings(): Boolean = settings.isNotEmpty() || zoneSettings.isNotEmpty() || radioSettings.isNotEmpty()

    /** These edits with the radio's settings [values] over its earlier ones; a null value clears a key. */
    fun withRadioSettings(values: Map<String, String?>): CodeplugEdits = copy(radioSettings = merged(radioSettings, values))

    /** These edits with zone [zoneId]'s settings [values] over its earlier ones; a null value clears a key. */
    fun withZoneSettings(zoneId: String, values: Map<String, String?>): CodeplugEdits =
        copy(zoneSettings = mergedAt(zoneSettings, zoneId, values))

    /** These edits with channel [channelId]'s settings [values] over its earlier ones; a null value clears a key. */
    fun withChannelSettings(channelId: String, values: Map<String, String?>): CodeplugEdits =
        copy(settings = mergedAt(settings, channelId, values))

    /** These edits without any radio-only setting. */
    fun withoutSettings(): CodeplugEdits = copy(settings = emptyMap(), zoneSettings = emptyMap(), radioSettings = emptyMap())

    /** These edits with [zones] and [unzoned] as the whole layout, or none for null. */
    fun withLayout(zones: List<LayoutZone>?, unzoned: List<String> = emptyList()): CodeplugEdits =
        copy(zones = zones, unzoned = if (zones == null) emptyList() else unzoned)

    /**
     * These edits with [lists] and [unscanned] as the whole scan list layout, or none for null. A layout takes over
     * the channels' scan list edits, which are dropped: the layout holds what they did (ADR-0050, decision 8).
     */
    fun withScanLayout(lists: List<LayoutScanList>?, unscanned: List<String> = emptyList()): CodeplugEdits {
        if (lists == null) return copy(scanLists = null, unscanned = emptyList())
        val fields = channels.mapValues { (_, fields) -> fields - SCAN_LIST }.filterValues { it.isNotEmpty() }
        return copy(scanLists = lists, unscanned = unscanned, channels = fields)
    }

    /** These edits with [channelId]'s [fields] set, over its earlier ones. */
    fun withFields(channelId: String, fields: Map<String, String?>): CodeplugEdits =
        copy(channels = channels + (channelId to channels[channelId].orEmpty() + fields))

    /** These edits without [channelId]'s edit to [field]. */
    fun withoutField(channelId: String, field: String): CodeplugEdits {
        val left = channels[channelId].orEmpty() - field
        return copy(channels = if (left.isEmpty()) channels - channelId else channels + (channelId to left))
    }

    fun withHidden(channelId: String, hidden: Boolean): CodeplugEdits =
        copy(hidden = if (hidden) this.hidden + channelId else this.hidden - channelId)

    /** These edits without any channel's fields, hidden channels or own settings; the zone layout and the zones' and radio's settings stay. */
    fun withoutChannelEdits(): CodeplugEdits = copy(channels = emptyMap(), hidden = emptySet(), settings = emptyMap())

    /** These edits without any of [channelId]'s. */
    fun without(channelId: String): CodeplugEdits = copy(channels = channels - channelId, hidden = hidden - channelId, settings = settings - channelId)

    /** The added channel [id], or null. */
    fun added(id: String): AddedChannel? = added.firstOrNull { it.id == id }

    /**
     * The id the next added channel of [layer] gets, one past the highest in use: `hand-<n>` in the
     * common layer, `hand-r<n>` in a radio's, so a radio's never takes a common one's id.
     */
    fun nextAddedId(layer: String = COMMON): String {
        val prefix = if (layer == COMMON) AddedChannel.PREFIX else AddedChannel.RADIO_PREFIX
        return prefix + ((added.mapNotNull { it.id.removePrefix(prefix).toIntOrNull() }.maxOrNull() ?: 0) + 1)
    }

    /** These edits with [channel] added, or replacing the added channel with its id. */
    fun withAdded(channel: AddedChannel): CodeplugEdits =
        copy(added = if (added(channel.id) == null) added + channel else added.map { if (it.id == channel.id) channel else it })

    /** These edits without the added channel [id], in the layout and the hidden channels too. */
    fun withoutAdded(id: String): CodeplugEdits = copy(
        added = added.filterNot { it.id == id },
        channels = channels - id,
        hidden = hidden - id,
        settings = settings - id,
        zones = zones?.map { it.copy(channelIds = it.channelIds - id) },
        unzoned = unzoned - id,
        scanLists = scanLists?.map { it.copy(channelIds = it.channelIds - id) },
        unscanned = unscanned - id,
    )

    /** The channel ids these edits name, radio-only settings included; the added channels are not among them. */
    fun channelIds(): Set<String> = channels.keys + hidden + settings.keys - added.map { it.id }.toSet()

    private fun mergedAt(
        all: Map<String, Map<String, String?>>,
        id: String,
        values: Map<String, String?>,
    ): Map<String, Map<String, String?>> {
        val left = merged(all[id].orEmpty(), values)
        return if (left.isEmpty()) all - id else all + (id to left)
    }

    /** [old] with [values] over it, a null value removing its key: a cleared setting is not stored. */
    private fun merged(old: Map<String, String?>, values: Map<String, String?>): Map<String, String?> =
        (old + values).filterValues { it != null }

    companion object {
        const val VERSION = 1

        /** The layer replayed after the transform chain, for every radio of the recipe. */
        const val COMMON = "common"

        /** The channel field naming its scan list. */
        const val SCAN_LIST = "scanList"
    }
}
