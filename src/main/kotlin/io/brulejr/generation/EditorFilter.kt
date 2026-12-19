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

import java.net.URLEncoder

/**
 * The codeplug editor grid's filters (ADR-0051), carried by every editor request and kept in the Edits tab's address.
 * All of them must match. Blank means not filtered.
 *
 * @property zone the Show menu: a zone id, `none` for the channels in no zone, or `scan:<id>` for a scan list
 * @property q text found anywhere, ignoring case, in a channel's name, callsign, city, talkgroup, zone or scan list
 * @property region a repeater's short region (`VT`), or `none` for the channels without one
 * @property mode `dmr` or `fm`
 * @property band a band as [io.brulejr.pluginapi.radio.Bands] names it
 * @property status `edited`, `added` or `hidden`
 * @property zq the Zones panel's search: text found in a zone's name, ignoring case (ADR-0051, decision 6)
 * @property sq the Scan lists panel's search: text found in a list's name, ignoring case
 */
data class EditorFilter(
    val zone: String = "",
    val q: String = "",
    val region: String = "",
    val mode: String = "",
    val band: String = "",
    val status: String = "",
    val zq: String = "",
    val sq: String = "",
) {
    /** Whether a filter other than the Show menu narrows the grid; channels are moved within a zone or list only without one. */
    val narrowed: Boolean get() = q.isNotEmpty() || region.isNotEmpty() || mode.isNotEmpty() || band.isNotEmpty() || status.isNotEmpty()

    /** Whether any of the grid's filters is set, the Show menu's included; the panels' searches are not the grid's. */
    val any: Boolean get() = narrowed || zone.isNotEmpty()

    /** The filters set, as request parameters, in a fixed order. */
    fun params(): List<Pair<String, String>> =
        listOf("zone" to zone, "q" to q, "region" to region, "mode" to mode, "band" to band, "status" to status, "zq" to zq, "sq" to sq)
            .filter { it.second.isNotEmpty() }

    /** The filters as an editor request's query string, without its `?`: always the Show menu's `zone`, then those set. */
    fun query(): String = encode(listOf("zone" to zone) + params().filterNot { it.first == "zone" })

    /** The filters set, as the Edits tab's address shows them: empty for none (ADR-0051). */
    fun address(): String = encode(params())

    private fun encode(pairs: List<Pair<String, String>>): String =
        pairs.joinToString("&") { (key, value) -> key + "=" + URLEncoder.encode(value, Charsets.UTF_8) }

    /** These filters but the Show menu's, which belongs to one layer. */
    fun withoutZone(): EditorFilter = copy(zone = "")

    companion object {
        /** The filters in [params], trimmed; the Show menu's old `hidden` is read as the hidden status. */
        fun of(params: Map<String, String>): EditorFilter {
            fun value(key: String) = params[key]?.trim().orEmpty()
            val zone = value("zone")
            val hidden = zone == CodeplugEditorView.HIDDEN
            return EditorFilter(
                zone = if (hidden) "" else zone,
                q = value("q").take(MAX_QUERY),
                region = value("region"),
                mode = value("mode").lowercase(),
                band = value("band"),
                status = if (hidden) CodeplugEditorView.HIDDEN else value("status").lowercase(),
                zq = value("zq").take(MAX_QUERY),
                sq = value("sq").take(MAX_QUERY),
            )
        }

        /** The longest search kept. */
        const val MAX_QUERY = 100
    }
}
