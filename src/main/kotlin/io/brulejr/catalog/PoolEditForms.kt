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

import io.brulejr.pluginapi.place.Places

// Edit forms for the pool pages (ADR-0022): values as people type them, tones in hertz.

/** A field's value as shown in a form: tones as `110.9` or `D023N`, regions short (`VT`). */
fun displayValue(field: String, stored: String?): String =
    when (field) {
        "rxTone", "txTone" -> toneLabel(stored)
        "region" -> Places.shortRegion(stored)
        else -> stored
    } ?: ""

/** The rows of a repeater's edit form; [submitted] and [shown] hold a form sent back with errors. */
fun repeaterEditRows(
    detail: RepeaterDetail,
    submitted: Map<String, String> = emptyMap(),
    shown: Map<String, String> = emptyMap(),
    errors: Map<String, String> = emptyMap(),
): List<EditRow> = REPEATER_EDITABLE.map { field ->
    val now = displayValue(field, detail.fields.valueOf(field))
    EditRow(
        field = field,
        label = FIELD_LABELS.getValue(field),
        value = submitted[field] ?: now,
        shown = shown[field] ?: now,
        merged = displayValue(field, detail.merged.valueOf(field)).ifEmpty { null },
        edited = detail.edits.containsKey(field),
        error = errors[field],
    )
}

fun simplexEditRows(
    detail: SimplexDetail,
    submitted: Map<String, String> = emptyMap(),
    shown: Map<String, String> = emptyMap(),
    errors: Map<String, String> = emptyMap(),
): List<EditRow> = SIMPLEX_EDITABLE.map { field ->
    val now = displayValue(field, detail.fields.valueOf(field))
    EditRow(
        field = field,
        label = FIELD_LABELS.getValue(field),
        value = submitted[field] ?: now,
        shown = shown[field] ?: now,
        merged = displayValue(field, detail.merged.valueOf(field)).ifEmpty { null },
        edited = detail.edits.containsKey(field),
        error = errors[field],
    )
}

/** Form parameters named `prefix.field`, by field. */
fun formValues(parameters: Map<String, Array<String>>, prefix: String): Map<String, String> =
    parameters.filterKeys { it.startsWith("$prefix.") }.map { (key, values) -> key.removePrefix("$prefix.") to values.first() }.toMap()

/** The fields whose submitted value differs from the one the form showed: the user's changes. */
fun changedFields(submitted: Map<String, String>, shown: Map<String, String>): Map<String, String?> =
    submitted.filter { (field, value) -> value.trim() != shown[field]?.trim().orEmpty() }

/** The editable fields of a form for a record added by hand. */
fun newRecordRows(fields: List<String>, values: Map<String, String>, errors: Map<String, String>): List<EditRow> =
    fields.map { field -> EditRow(field, FIELD_LABELS.getValue(field), values[field] ?: "", "", null, edited = false, error = errors[field]) }
