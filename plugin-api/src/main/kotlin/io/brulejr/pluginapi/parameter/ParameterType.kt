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

package io.brulejr.pluginapi.parameter

/**
 * The type of a plugin parameter, which says how its text value is read and checked
 * (ADR-0018). [kind] names the type in JSON, so forms can be rendered from it.
 */
sealed interface ParameterType {
    val kind: String

    /**
     * Text, at most [maxLength] characters and matching [pattern] when given. With [lines] above 1 it is a block of
     * that many lines on the form, its line breaks kept as `\n` (ADR-0049).
     */
    data class Text(val maxLength: Int? = null, val pattern: String? = null, val lines: Int = 1) : ParameterType {
        init {
            require(lines >= 1) { "lines must be at least 1" }
            maxLength?.let { require(it > 0) { "maxLength must be positive" } }
            pattern?.let { Regex(it) }
        }

        override val kind: String get() = "text"
    }

    data class Integer(val min: Long? = null, val max: Long? = null) : ParameterType {
        init {
            if (min != null && max != null) require(min <= max) { "min $min is above max $max" }
        }

        override val kind: String get() = "integer"
    }

    data class Decimal(val min: Double? = null, val max: Double? = null) : ParameterType {
        init {
            if (min != null && max != null) require(min <= max) { "min $min is above max $max" }
        }

        override val kind: String get() = "decimal"
    }

    data object Bool : ParameterType {
        override val kind: String get() = "bool"
    }

    data class Choice(val options: List<ParameterOption>, val multiple: Boolean = false) : ParameterType {
        init {
            require(options.isNotEmpty()) { "a choice needs options" }
            val duplicates = options.groupBy { it.value }.filterValues { it.size > 1 }.keys
            require(duplicates.isEmpty()) { "duplicate option values $duplicates" }
        }

        override val kind: String get() = "choice"
    }

    /** A position, written `latitude,longitude` in decimal degrees. */
    data object GeoPoint : ParameterType {
        override val kind: String get() = "geoPoint"
    }

    /** A distance in kilometres, above 0 and at most [maxKm]. */
    data class Distance(val maxKm: Double) : ParameterType {
        init {
            require(maxKm > 0) { "maxKm must be positive" }
        }

        override val kind: String get() = "distance"
    }

    /**
     * A file, never a value: a source's import reaches it as `SourceContext.upload`, a target's
     * base file, kept with the recipe, as `TargetContext.file(key)` (ADR-0030).
     */
    data class Upload(val accept: List<String>) : ParameterType {
        override val kind: String get() = "upload"
    }
}
