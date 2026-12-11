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

import io.brulejr.pluginapi.radio.GeoPoint
import io.brulejr.pluginapi.source.RepeaterStatus
import io.brulejr.pluginapi.source.SourceRepeater

/**
 * A repeater's values as one source reports them (stored as `repeater_provenance.fields`), or
 * as merged into the `repeater` row. Tones are their text codes (ADR-0012).
 */
data class RepeaterFields(
    val callsign: String?,
    val name: String,
    val rxHz: Long,
    val txHz: Long,
    val mode: String,
    val colorCode: Int? = null,
    val rxTone: String? = null,
    val txTone: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val city: String? = null,
    val region: String? = null,
    val country: String? = null,
    val network: String? = null,
    val status: String = RepeaterStatus.UNKNOWN.name,
) {
    /** The callsign, or the name when no source knows the callsign. */
    fun label(): String = callsign ?: name

    fun location(): GeoPoint? = if (lat != null && lon != null) GeoPoint(lat, lon) else null

    companion object {
        /** Callsigns are stored upper case: they are case-insensitive, and sources differ. */
        fun of(r: SourceRepeater) = RepeaterFields(
            callsign = r.callsign?.uppercase(),
            name = r.name,
            rxHz = r.rxHz,
            txHz = r.txHz,
            mode = r.mode.name,
            colorCode = r.colorCode,
            rxTone = r.rxTone?.text,
            txTone = r.txTone?.text,
            lat = r.location?.latitude,
            lon = r.location?.longitude,
            city = r.city,
            region = r.region,
            country = r.country,
            network = r.network,
            status = r.status.name,
        )

        /** Fields compared for conflicts; positions always differ a little and are left out. */
        val COMPARED: Map<String, (RepeaterFields) -> Any?> = linkedMapOf(
            "callsign" to { it.callsign },
            "name" to { it.name },
            "mode" to { it.mode },
            "colorCode" to { it.colorCode },
            "rxTone" to { it.rxTone },
            "txTone" to { it.txTone },
            "city" to { it.city },
            "region" to { it.region },
            "country" to { it.country },
            "network" to { it.network },
        )

        /**
         * Merges records ordered best first (PLAN.md §6.2): each field from the first record
         * that has it. Frequencies, callsign, name and mode always come from the first; the
         * position comes whole from one record.
         */
        fun merge(ordered: List<RepeaterFields>): RepeaterFields {
            val first = ordered.first()
            fun <V> pick(get: (RepeaterFields) -> V?): V? = ordered.firstNotNullOfOrNull(get)
            val located = ordered.firstOrNull { it.lat != null && it.lon != null }
            return first.copy(
                colorCode = pick { it.colorCode },
                rxTone = pick { it.rxTone },
                txTone = pick { it.txTone },
                lat = located?.lat,
                lon = located?.lon,
                city = pick { it.city },
                region = pick { it.region },
                country = pick { it.country },
                network = pick { it.network },
                status = ordered.firstOrNull { it.status != RepeaterStatus.UNKNOWN.name }?.status ?: first.status,
            )
        }
    }
}
