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

package io.brulejr.catalog

/**
 * One field of an edit form: what the input holds ([value]), what the page showed when the
 * form was drawn ([shown], sent back so only changed fields are saved), the merged value from
 * the sources ([merged]), and whether the user's edit is in force.
 */
data class EditRow(
    val field: String,
    val label: String,
    val value: String,
    val shown: String,
    val merged: String?,
    val edited: Boolean,
    val error: String?,
) {
    // The input's attributes; null leaves one out.
    val inputType: String
        get() = if (this.field == "colorCode") "number" else "text"
    val min: String?
        get() = if (this.field == "colorCode") "0" else null
    val max: String?
        get() = if (this.field == "colorCode") "15" else null
    val maxLength: String?
        get() = when (this.field) {
            "callsign" -> "10"
            "country" -> "2"
            "network" -> "100"
            else -> "200"
        }
    val inputMode: String?
        get() = if (this.field == "lat" || this.field == "lon") "decimal" else null
    val placeholder: String?
        get() = when (this.field) {
            "rxTone", "txTone" -> "none, or 110.9 or D023N"
            "country" -> "US"
            else -> null
        }
}
