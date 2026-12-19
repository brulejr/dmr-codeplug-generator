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

import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.radio.Bands
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.recipe.LayoutScanList
import io.brulejr.recipe.LayoutZone
import io.brulejr.recipe.Recipe
import java.net.URLEncoder

/**
 * A layer of a recipe's codeplug as the editor shows it (ADR-0045).
 *
 * @property owned whether the viewer owns the recipe and so can change its edits
 * @property rows every channel the transforms made, in the layout's order, hidden ones included
 * @property layout the zones as they apply: the edited layout, or the transforms' zones
 * @property laidOut whether the layer has an edited layout
 * @property original the transforms' zones, which the edited layout is marked against
 * @property scanLists the scan list names the edited codeplug has, for the editor's suggestions
 * @property unused the edited channel ids the codeplug lacks now
 * @property networks the networks of the talkgroups the viewer can see, for adding a DMR channel
 * @property layers the layers the editor offers: common, then one per radio of the recipe
 * @property settingSpecs a radio layer's radio-only settings its target offers (ADR-0047); none for the common layer
 * @property radioSettings the radio layer's own values for the whole radio, by key
 * @property zoneSettings the radio layer's own values per zone id, by key
 * @property scanLayout the scan lists as they apply (ADR-0050): the edited layout, or the transforms' lists with the
 *   channels' scan list edits
 * @property scanLaidOut whether the layer has an edited scan list layout
 * @property scanOriginal the ids of the lists the layer has without its layout, which added lists are marked against
 * @property hasScanLists whether the layer's radio has scan lists; the common layer always does
 */
data class CodeplugEditorView(
    val recipe: Recipe,
    val layer: String,
    val owned: Boolean,
    val rows: List<EditorRow>,
    val layout: ZoneLayout,
    val laidOut: Boolean,
    val original: ZoneLayout,
    val scanLists: List<String>,
    val unused: List<String>,
    val networks: List<String> = emptyList(),
    val layers: List<EditorLayer> = emptyList(),
    val settingSpecs: List<ParameterSpec> = emptyList(),
    val radioSettings: Map<String, String> = emptyMap(),
    val zoneSettings: Map<String, Map<String, String>> = emptyMap(),
    val scanLayout: ScanListLayout = ScanListLayout(emptyList(), emptyList()),
    val scanLaidOut: Boolean = false,
    val scanOriginal: Set<String> = emptySet(),
    val hasScanLists: Boolean = true,
) {
    /** Whether the layer has radio-only settings to show: a radio's, whose target offers some. */
    val hasSettings: Boolean get() = settingSpecs.isNotEmpty()

    /** What [key] is without the radio's own value: its default. */
    fun radioInherited(key: String): String? = settingSpecs.firstOrNull { it.key == key }?.default

    /** What [key] is for zone [zoneId] without its own value: the radio's, else the default. */
    fun zoneInherited(key: String): String? = radioSettings[key] ?: radioInherited(key)

    /** What [key] is for [row] without its own value: its first zone's, else the radio's, else the default. */
    fun channelInherited(row: EditorRow, key: String): String? = row.zoneId?.let { zoneSettings[it]?.get(key) } ?: zoneInherited(key)

    /** [value] of setting [key] as people read it. */
    fun settingText(key: String, value: String?): String =
        settingSpecs.firstOrNull { it.key == key }?.let { settingText(it, value) } ?: (value ?: "-")

    /** Zone [zoneId]'s own settings as people read them, `Label: value`, for its folded summary. */
    fun zoneSettingsText(zoneId: String): String =
        settingSpecs.filter { it.key in zoneSettings[zoneId].orEmpty() }.joinToString(", ") { "${it.label}: ${settingText(it, zoneSettings.getValue(zoneId)[it.key])}" }

    /** [layerVals] with [extra] added, for a button that sends its own values. */
    fun layerValsWith(extra: Map<String, String>): String =
        (mapOf("layer" to layer) + extra).entries.joinToString(",", "{", "}") { (k, v) -> "\"$k\":\"$v\"" }

    /** Whether this is a radio's layer, after its fit, rather than the common one. */
    val radio: Boolean get() = layer != CodeplugEdits.COMMON

    /** The layer the editor shows, as the layer menu has it. */
    val current: EditorLayer get() = layers.firstOrNull { it.value == layer } ?: EditorLayer(layer, layer, null)

    /** The page's address for this layer: the common layer's has no `layer`. */
    val path: String get() = pathOf(layer)

    /** The page's address for layer [value], with [filter] (ADR-0051). */
    fun pathOf(value: String, filter: EditorFilter = EditorFilter()): String {
        val query = listOfNotNull(
            if (value == CodeplugEdits.COMMON) null else "layer=" + URLEncoder.encode(value, Charsets.UTF_8),
            filter.address().ifEmpty { null },
        ).joinToString("&")
        return "/recipes/${recipe.id}/edits" + if (query.isEmpty()) "" else "?$query"
    }

    /** The `hx-vals` every request of the page carries, so it acts on this layer. */
    val layerVals: String get() = "{\"layer\":\"$layer\"}"

    /** The radio's limits in words, for a radio layer's lead text; empty for the common layer. */
    val limitsText: String get() {
        val limits = current.limits ?: return ""
        return listOfNotNull(
            limits.channelNameLength?.let { "channel names of $it characters" },
            limits.maxChannelsPerZone?.let { "${"%,d".format(it)} channels a zone" },
            limits.maxZones?.let { "${"%,d".format(it)} zones" },
            limits.maxChannels?.let { "${"%,d".format(it)} channels" },
        ).joinToString(", ")
    }

    /** How many channels the layer adds by hand. */
    val added: Int get() = rows.count { it.added }

    /** The name of zone [zoneId], or null for none. */
    fun zoneName(zoneId: String?): String? = layout.zones.firstOrNull { it.id == zoneId }?.name

    /** The zones, by id and name, in order. */
    val zones: List<Pair<String, String>> get() = layout.zones.map { it.id to it.name }

    /**
     * The rows [filter] picks: every row (`""`), a zone's by id in its order (a channel in several
     * zones shows in each), those in no zone (`none`), the hidden ones (`hidden`), or a scan list's
     * (`scan:<id>`) in its order (ADR-0050).
     */
    private fun shown(filter: String): List<EditorRow> = when (filter) {
        "" -> rows
        NONE -> rows.filter { it.zoneId == null }
        HIDDEN -> rows.filter { it.hidden }
        else -> {
            val byId = rows.associateBy { it.channel.id }
            val ids = scanListOfFilter(filter)?.let { scanLayout.list(it)?.channelIds }
                ?: layout.zones.firstOrNull { it.id == filter }?.channelIds
            ids.orEmpty().mapNotNull { byId[it] }
        }
    }

    /** [filter] when it still picks something this editor has, else every row (`""`). */
    fun filter(filter: String): String =
        if (filter == "" || filter == NONE || filter == HIDDEN || layout.zones.any { it.id == filter } || isScanList(filter)) filter else ""

    /**
     * [filter] with each value this editor cannot pick dropped (ADR-0051): a zone or scan list of another layer, a mode,
     * band or status it does not know. A region or search is kept: it may just match nothing.
     */
    fun filter(filter: EditorFilter): EditorFilter = filter.copy(
        zone = filter(filter.zone),
        mode = filter.mode.takeIf { it in MODES }.orEmpty(),
        band = filter.band.takeIf { it in Bands.ALL || it == OTHER_BAND }.orEmpty(),
        status = filter.status.takeIf { it in STATUSES }.orEmpty(),
    )

    /** The rows [filter] picks, in the order the Show menu gives them (ADR-0051). */
    fun rows(filter: EditorFilter): List<EditorRow> {
        val q = filter.q.lowercase()
        return shown(filter.zone).filter { row ->
            (q.isEmpty() || haystack(row).any { it.lowercase().contains(q) }) &&
                (filter.region.isEmpty() || (row.region ?: NONE).equals(filter.region, ignoreCase = true)) &&
                (filter.mode.isEmpty() || row.channel.mode.equals(filter.mode, ignoreCase = true)) &&
                (filter.band.isEmpty() || row.band.ifEmpty { OTHER_BAND } == filter.band) &&
                when (filter.status) {
                    EDITED -> edited(row)
                    ADDED -> row.added
                    HIDDEN -> row.hidden
                    else -> true
                }
        }
    }

    /** What the search looks in for [row]. */
    private fun haystack(row: EditorRow): List<String> =
        listOfNotNull(row.channel.name, row.callsign, row.city, row.channel.talkgroup, row.zone, row.channel.scanList)

    /** Whether the layer changes [row] in any way: a field, a setting, its zone, or hiding it. */
    fun edited(row: EditorRow): Boolean = row.edited.isNotEmpty() || row.settings.isNotEmpty() || row.hidden || zoneEdited(row)

    /** The zones whose names hold [zq], ignoring case, each with its place in the layout (ADR-0051, decision 6). */
    fun zonesMatching(zq: String): List<IndexedValue<LayoutZone>> =
        layout.zones.withIndex().filter { zq.isEmpty() || it.value.name.contains(zq, ignoreCase = true) }

    /** The scan lists whose names hold [sq], ignoring case, each with its place in the layout. */
    fun scanListsMatching(sq: String): List<IndexedValue<LayoutScanList>> =
        scanLayout.lists.withIndex().filter { sq.isEmpty() || it.value.name.contains(sq, ignoreCase = true) }

    /** The regions the layer's channels are in, sorted, then `none` when some have none. */
    val regions: List<String> get() {
        val found = rows.mapNotNull { it.region }.distinct().sorted()
        return if (rows.any { it.region == null }) found + NONE else found
    }

    /** The bands the layer's channels are on, lowest first, then [OTHER_BAND] when some are outside them. */
    val bands: List<String> get() {
        val found = rows.map { it.band }.toSet()
        return Bands.ALL.filter { it in found } + if ("" in found) listOf(OTHER_BAND) else emptyList()
    }

    /** Whether [filter] picks one scan list, whose channels can then be moved up and down. */
    fun isScanList(filter: String): Boolean = hasScanLists && scanLayout.list(scanListOfFilter(filter)) != null

    /** The scan list id [filter] names (`scan:<id>`), or null. */
    fun scanListOfFilter(filter: String): String? = filter.takeIf { it.startsWith(SCAN) }?.removePrefix(SCAN)

    /** The filter value showing scan list [listId]. */
    fun scanFilter(listId: String): String = SCAN + listId

    /** The scan lists, by id and name, in order. */
    val scanListsInOrder: List<Pair<String, String>> get() = scanLayout.lists.map { it.id to it.name }

    /** The id of the list a channel's scan list cell moves [row] out of: the one the filter shows, else its first. */
    fun scanFrom(row: EditorRow, filter: String): String? = scanListOfFilter(filter)?.takeIf { isScanList(filter) } ?: scanLayout.listOf(row.channel.id)

    /** Whether scan list [listId] was added by hand. */
    fun scanListAdded(listId: String): Boolean = scanLaidOut && listId !in scanOriginal

    /** How many channels the layout puts in no scan list. */
    val unscannedCount: Int get() = scanLayout.unscanned.size

    /** Whether [filter] picks one zone, whose channels can then be moved up and down. */
    fun isZone(filter: String): Boolean = layout.zones.any { it.id == filter }

    /** Whether the layer edits a channel's fields or hides one, of the codeplug or gone from it. */
    val channelsEdited: Boolean get() = unused.isNotEmpty() || rows.any { it.hidden || it.edited.isNotEmpty() || it.settings.isNotEmpty() }

    /** Whether zone [zoneId] was added by hand. */
    fun zoneAdded(zoneId: String): Boolean = original.zones.none { it.id == zoneId }

    /** Whether zone [zoneId] has a name other than the transforms'. */
    fun zoneRenamed(zoneId: String): Boolean = laidOut && name(original, zoneId)?.let { it != name(layout, zoneId) } ?: false

    /** Whether zone [zoneId] holds other channels than the transforms', or in another order. */
    fun zoneChannelsEdited(zoneId: String): Boolean = laidOut &&
        original.zones.firstOrNull { it.id == zoneId }?.let { it.channelIds != layout.zones.firstOrNull { z -> z.id == zoneId }?.channelIds } ?: false

    /** Whether [row]'s first zone is another than the transforms' for it. */
    fun zoneEdited(row: EditorRow): Boolean = laidOut && row.zoneId != original.zoneOf(row.channel.id)

    /** Whether [row] can go back to the transforms' zone for it: that zone is still laid out, or was none. */
    fun zoneUndoable(row: EditorRow): Boolean = original.zoneOf(row.channel.id).let { it == null || layout.zones.any { z -> z.id == it } }

    private fun name(of: ZoneLayout, zoneId: String): String? = of.zones.firstOrNull { it.id == zoneId }?.name

    /** How many channels zone [zoneId] holds. */
    fun count(zoneId: String): Int = layout.zones.firstOrNull { it.id == zoneId }?.channelIds?.size ?: 0

    companion object {
        const val NONE = "none"
        const val HIDDEN = "hidden"
        const val SCAN = "scan:"
        const val EDITED = "edited"
        const val ADDED = "added"

        /** The band filter's value for the channels outside every band, named as the transforms name such a group. */
        const val OTHER_BAND = "Other"
        val MODES = setOf("dmr", "fm")
        val STATUSES = setOf(EDITED, ADDED, HIDDEN)
    }
}
