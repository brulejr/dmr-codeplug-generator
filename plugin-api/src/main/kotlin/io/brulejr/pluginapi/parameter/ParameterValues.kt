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

import io.brulejr.pluginapi.radio.GeoPoint

/**
 * A plugin's parameter values after the `plugin` feature has read and checked them against
 * the plugin's specs: each value already has its type's Kotlin type. Absent optional values
 * are missing from the map; a missing yes/no value reads as false.
 */
data class ParameterValues(val values: Map<String, Any> = emptyMap()) {

    fun has(key: String): Boolean = key in values

    fun text(key: String): String? = get(key)

    fun integer(key: String): Long? = get(key)

    fun decimal(key: String): Double? = get(key)

    fun bool(key: String): Boolean = get<Boolean>(key) ?: false

    fun choice(key: String): String? = get(key)

    fun choices(key: String): List<String> = get<List<*>>(key)?.map { it as String } ?: emptyList()

    fun geoPoint(key: String): GeoPoint? = get(key)

    fun distanceKm(key: String): Double? = get(key)

    private inline fun <reified T> get(key: String): T? {
        val value = values[key] ?: return null
        return value as? T
            ?: throw IllegalArgumentException("parameter '$key' holds a ${value::class.simpleName}, not a ${T::class.simpleName}")
    }

    companion object {
        val EMPTY = ParameterValues()
    }
}
