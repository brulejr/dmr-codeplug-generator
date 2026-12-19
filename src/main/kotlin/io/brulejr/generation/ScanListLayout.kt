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
import io.brulejr.recipe.LayoutScanList

/**
 * A layer's scan lists as they apply to a codeplug (ADR-0050): the edited layout, or the lists the transforms and the
 * channels' scan list edits give when the layer has none, over the codeplug's channels, hidden ones included.
 *
 * @property lists each list's channels in order; channels gone from the codeplug are left out
 * @property unscanned the channels in no list, in order
 * @property added the channels the edited layout did not place (new to the pool), by id, with the name of the list
 *   they joined, or null for none
 */
data class ScanListLayout(
    val lists: List<LayoutScanList>,
    val unscanned: List<String>,
    val added: Map<String, String?> = emptyMap(),
) {
    /** Each channel's first list, worked out once: the editor asks for every channel. */
    private val firstList: Map<String, String> by lazy {
        buildMap { lists.forEach { list -> list.channelIds.forEach { putIfAbsent(it, list.id) } } }
    }

    /** The id of the first list holding [channelId]; null for none. */
    fun listOf(channelId: String): String? = firstList[channelId]

    /** The list [listId], or null. */
    fun list(listId: String?): LayoutScanList? = lists.firstOrNull { it.id == listId }

    // The editor's changes to a layout (ADR-0050). Each refuses an unknown list or channel with a
    // [CodeplugEditException]; names are checked when the layout is saved ([checkScanLayout]).

    /** List [listId] named [name]. */
    fun renamed(listId: String, name: String): ScanListLayout = changed(listId) { it.copy(name = name.trim()) }

    /** A new, empty list named [name] at the end, with an id made from the name. */
    fun withList(name: String): ScanListLayout {
        val base = StableIds.scanList(name.trim())
        val taken = lists.map { it.id }.toSet()
        val id = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
        return copy(lists = lists + LayoutScanList(id, name.trim(), emptyList()))
    }

    /** Without list [listId]; its channels in no other list go to no list. */
    fun withoutList(listId: String): ScanListLayout {
        val list = existing(listId)
        val left = lists.filterNot { it.id == listId }
        val still = left.flatMap { it.channelIds }.toSet()
        return copy(lists = left, unscanned = unscanned + list.channelIds.filterNot { it in still || it in unscanned })
    }

    /** List [listId] moved [delta] places (up for negative), kept within the layout. */
    fun listMoved(listId: String, delta: Int): ScanListLayout = copy(lists = moved(lists, lists.indexOf(existing(listId)), delta))

    /**
     * Channel [channelId] taken out of list [fromList] (or out of no list, for null) and put at the end of the list
     * named [toName], ignoring case, a new list when there is none by that name (or in no list, for null or blank).
     * Its other lists keep it.
     */
    fun channelMoved(channelId: String, fromList: String?, toName: String?): ScanListLayout {
        val name = toName?.trim().orEmpty()
        var layout = this
        val toList = if (name.isEmpty()) null else lists.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
            ?: withList(name).also { layout = it }.lists.last().id
        if (fromList == toList) return this
        if (fromList == null && channelId in layout.lists.flatMap { it.channelIds }) throw CodeplugEditException(mapOf("channel" to "is not in no scan list"))
        if (fromList != null && channelId !in layout.existing(fromList).channelIds) throw CodeplugEditException(mapOf("channel" to "is not in that scan list"))
        var lists = layout.lists.map { if (it.id == fromList) it.copy(channelIds = it.channelIds - channelId) else it }
        lists = lists.map { if (it.id == toList && channelId !in it.channelIds) it.copy(channelIds = it.channelIds + channelId) else it }
        val inAny = lists.any { channelId in it.channelIds }
        val unscanned = if (inAny) unscanned - channelId else if (channelId in unscanned) unscanned else unscanned + channelId
        return copy(lists = lists, unscanned = unscanned)
    }

    /** Channel [channelId] moved [delta] places within list [listId], kept within the list. */
    fun channelMovedWithin(listId: String, channelId: String, delta: Int): ScanListLayout = changed(listId) {
        val from = it.channelIds.indexOf(channelId)
        if (from < 0) throw CodeplugEditException(mapOf("channel" to "is not in that scan list"))
        it.copy(channelIds = moved(it.channelIds, from, delta))
    }

    private fun existing(listId: String): LayoutScanList =
        lists.firstOrNull { it.id == listId } ?: throw CodeplugEditException(mapOf("scanList" to "is not a scan list of this codeplug"))

    private fun changed(listId: String, change: (LayoutScanList) -> LayoutScanList): ScanListLayout {
        val list = existing(listId)
        return copy(lists = lists.map { if (it.id == list.id) change(it) else it })
    }

    private fun <T> moved(list: List<T>, from: Int, delta: Int): List<T> {
        val to = (from + delta).coerceIn(0, list.size - 1)
        if (to == from) return list
        return list.toMutableList().apply { add(to, removeAt(from)) }
    }
}
