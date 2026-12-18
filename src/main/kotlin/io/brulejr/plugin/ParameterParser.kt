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

package io.brulejr.plugin

import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.GeoPoint

/**
 * Reads a plugin's parameter values, as text, against its specs (ADR-0018):
 * - values are trimmed; a blank value counts as not given;
 * - a value not given takes the spec's default, else is an error if required;
 * - yes/no values are `true`, `false` or `on` (a checked box), any case; not given is false;
 * - multiple choices are comma-separated;
 * - positions are `latitude,longitude`; distances are kilometres;
 * - uploads arrive as the run's file, so they take no value;
 * - keys that are no parameter of the plugin are errors.
 *
 * Every problem is reported, in spec order, then unknown keys.
 */
object ParameterParser {

    fun parse(specs: List<ParameterSpec>, raw: Map<String, String>): ParameterResult {
        val values = mutableMapOf<String, Any>()
        val errors = mutableListOf<ParameterError>()
        for (spec in specs) {
            if (spec.type is ParameterType.Upload) {
                if (!raw[spec.key].isNullOrBlank()) errors += ParameterError(spec.key, "is a file upload, not a value")
                continue
            }
            val given = raw[spec.key]?.trim()?.takeIf { it.isNotEmpty() } ?: spec.default
            when {
                given != null -> read(spec.type, given).fold({ values[spec.key] = it }, { errors += ParameterError(spec.key, it.message!!) })
                spec.required -> errors += ParameterError(spec.key, "is required")
            }
        }
        val known = specs.map { it.key }.toSet()
        raw.keys.filterNot { it in known }.sorted().forEach { errors += ParameterError(it, "is not a parameter of this plugin") }
        return if (errors.isEmpty()) ParameterResult.Valid(ParameterValues(values)) else ParameterResult.Invalid(errors)
    }

    private fun read(type: ParameterType, text: String): Result<Any> = runCatching {
        when (type) {
            is ParameterType.Text -> text(type, text)
            is ParameterType.Integer -> integer(type, text)
            is ParameterType.Decimal -> inRange(decimal(text), type.min, type.max)
            ParameterType.Bool -> bool(text)
            is ParameterType.Choice -> choice(type, text)
            ParameterType.GeoPoint -> geoPoint(text)
            is ParameterType.Distance -> distance(type, text)
            is ParameterType.Upload -> invalid("is a file upload, not a value")
        }
    }

    private fun text(type: ParameterType.Text, given: String): String {
        // A block of lines keeps its breaks as \n, whatever the browser sent (ADR-0049).
        val text = if (type.lines > 1) given.replace("\r\n", "\n").replace('\r', '\n') else given
        type.maxLength?.let { if (text.length > it) invalid("must be at most $it characters") }
        type.pattern?.let { if (!Regex(it).matches(text)) invalid("is not in the expected format") }
        return text
    }

    private fun integer(type: ParameterType.Integer, text: String): Long {
        if (!INTEGER.matches(text)) invalid("must be a whole number")
        val value = text.toLongOrNull() ?: invalid("is too large")
        type.min?.let { if (value < it) invalid("must be at least $it") }
        type.max?.let { if (value > it) invalid("must be at most $it") }
        return value
    }

    private fun decimal(text: String): Double {
        if (!DECIMAL.matches(text)) invalid("must be a number, such as 12.5")
        return text.toDouble()
    }

    private fun inRange(value: Double, min: Double?, max: Double?): Double {
        min?.let { if (value < it) invalid("must be at least ${plain(it)}") }
        max?.let { if (value > it) invalid("must be at most ${plain(it)}") }
        return value
    }

    private fun bool(text: String): Boolean = when (text.lowercase()) {
        "true", "on" -> true
        "false" -> false
        else -> invalid("must be true or false")
    }

    private fun choice(type: ParameterType.Choice, text: String): Any {
        val chosen = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val allowed = type.options.map { it.value }
        val unknown = chosen.filterNot { it in allowed }
        if (unknown.isNotEmpty()) invalid("has no option ${unknown.joinToString(", ")}; choose from ${allowed.joinToString(", ")}")
        if (type.multiple) return chosen
        if (chosen.size != 1) invalid("takes one option")
        return chosen.single()
    }

    private fun geoPoint(text: String): GeoPoint {
        val parts = text.split(',').map { it.trim() }
        if (parts.size != 2 || parts.any { !DECIMAL.matches(it) }) invalid("must be latitude,longitude, such as 42.36,-71.06")
        val (latitude, longitude) = parts.map { it.toDouble() }
        return try {
            GeoPoint(latitude, longitude)
        } catch (e: IllegalArgumentException) {
            invalid("is not a position: ${e.message}")
        }
    }

    private fun distance(type: ParameterType.Distance, text: String): Double {
        val km = decimal(text)
        if (km <= 0) invalid("must be more than 0 km")
        if (km > type.maxKm) invalid("must be at most ${plain(type.maxKm)} km")
        return km
    }

    private fun plain(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

    private fun invalid(message: String): Nothing = throw IllegalArgumentException(message)

    private val INTEGER = Regex("^[+-]?\\d+$")
    private val DECIMAL = Regex("^[+-]?(\\d+(\\.\\d*)?|\\.\\d+)$")
}
