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

import io.brulejr.recipe.AddedChannel
import io.brulejr.recipe.CodeplugEdits
import io.brulejr.recipe.LayoutScanList
import io.brulejr.recipe.LayoutZone

/**
 * One layer of a recipe's codeplug edits, as the API returns it (ADR-0045).
 *
 * @property channels per channel id, its edited fields; a null value clears the field
 * @property hidden the hidden channel ids, sorted
 * @property unused the edited channel ids the codeplug built from the viewer's pool now lacks,
 *   sorted; null where the codeplug was not built to find them
 * @property scanLists the whole scan list layout (ADR-0050); null when the layer has none
 * @property unscanned with [scanLists], the channels it puts in no scan list
 * @property added the channels that exist only in this recipe, in the order they were added
 * @property settings a radio layer's radio-only settings per channel id (ADR-0047)
 * @property zoneSettings a radio layer's radio-only settings per zone id
 * @property radioSettings a radio layer's radio-only settings for all its channels
 */
data class CodeplugEditsView(
    val layer: String,
    val channels: Map<String, Map<String, String?>>,
    val hidden: List<String>,
    val unused: List<String>? = null,
    val zones: List<LayoutZone>? = null,
    val unzoned: List<String> = emptyList(),
    val scanLists: List<LayoutScanList>? = null,
    val unscanned: List<String> = emptyList(),
    val added: List<AddedChannel> = emptyList(),
    val settings: Map<String, Map<String, String?>> = emptyMap(),
    val zoneSettings: Map<String, Map<String, String?>> = emptyMap(),
    val radioSettings: Map<String, String?> = emptyMap(),
) {
    companion object {
        fun of(layer: String, edits: CodeplugEdits, unused: List<String>? = null) =
            CodeplugEditsView(
                layer, edits.channels.toSortedMap(), edits.hidden.sorted(), unused, edits.zones, edits.unzoned, edits.scanLists, edits.unscanned, edits.added,
                edits.settings.toSortedMap(), edits.zoneSettings.toSortedMap(), edits.radioSettings.toSortedMap(),
            )
    }
}
