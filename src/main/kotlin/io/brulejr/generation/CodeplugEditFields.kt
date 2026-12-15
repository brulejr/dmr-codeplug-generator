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

// The channel fields a codeplug edit can set (ADR-0045), and how their text values are checked.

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
