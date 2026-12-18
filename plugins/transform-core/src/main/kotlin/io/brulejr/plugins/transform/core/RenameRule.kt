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

package io.brulejr.plugins.transform.core

/**
 * One line of rename rules (ADR-0049): every match of [pattern] in a name is replaced by [replacement], in Java's
 * replacement syntax. A channel rule may be limited to a [mode] and to channels in a zone whose name matches [zones].
 *
 * @property line the line's number in its field, from 1, for the report
 * @property text the line as written, trimmed, for the report
 */
data class RenameRule(
    val line: Int,
    val text: String,
    val pattern: Regex,
    val replacement: String,
    val mode: Mode? = null,
    val zones: Regex? = null,
) {
    enum class Mode { DMR, FM }

    /** Whether the rule renames a channel, DMR when [digital], in the zones named [zoneNames]. */
    fun appliesTo(digital: Boolean, zoneNames: List<String>): Boolean =
        (mode == null || (mode == Mode.DMR) == digital) && (zones == null || zoneNames.any { zones.containsMatchIn(it) })
}
