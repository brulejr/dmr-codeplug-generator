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

package io.brulejr.plugins.source.radioidcontacts

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.place.Places
import io.brulejr.pluginapi.radio.DmrLimits
import io.brulejr.pluginapi.source.ContactDownload
import io.brulejr.pluginapi.source.ContactFilter
import io.brulejr.pluginapi.source.ContactSourcePlugin
import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVRecord
import java.io.InputStream

/**
 * RadioID's user list (`user.csv`: `RADIO_ID, CALLSIGN, FIRST_NAME, LAST_NAME, CITY, STATE,
 * COUNTRY`), read row by row and filtered as it goes (ADR-0025).
 */
class RadioidContactsPlugin(datafill: RadioidContactsDatafill) : ContactSourcePlugin {

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.CONTACT_SOURCE,
        name = "RadioID contacts",
        description = "The DMR user list from RadioID.net, streamed into codeplugs and never stored.",
    )

    override val download = ContactDownload(datafill.url, "radioid-user.csv")

    override fun read(input: InputStream, filter: ContactFilter, skipped: (String) -> Unit): Sequence<PrivateContact> {
        val parser = FORMAT.parse(input.bufferedReader(Charsets.UTF_8))
        val missing = COLUMNS.filterNot { it in parser.headerMap.keys }
        require(missing.isEmpty()) { "the contact file has no ${missing.joinToString(", ")} column; is it RadioID's user.csv?" }
        // Both sides normalized (ADR-0027), so `US`, `VT` and `Vermont` match RadioID's spelling.
        val countries = filter.countries.map { key(Places.country(it)) }.toSet()
        val regions = filter.regions.map { key(Places.region(it)) }.toSet()
        val countryKeys = HashMap<String?, String>()
        val regionKeys = HashMap<Pair<String?, String?>, String>()
        fun countryKey(c: PrivateContact) = countryKeys.getOrPut(c.country) { key(Places.country(c.country)) }
        fun regionKey(c: PrivateContact) = regionKeys.getOrPut(c.region to c.country) { key(Places.region(c.region, c.country)) }
        val contacts = parser.asSequence()
            .mapNotNull { record -> contact(record, skipped) }
            .filter { countries.isEmpty() || countryKey(it) in countries }
            .filter { regions.isEmpty() || regionKey(it) in regions }
        return filter.limit?.let { contacts.take(it) } ?: contacts
    }

    private fun contact(record: CSVRecord, skipped: (String) -> Unit): PrivateContact? {
        if (!record.isConsistent) {
            skipped("line ${record.recordNumber + 1}: wrong number of columns")
            return null
        }
        val id = record[RADIO_ID].trim().toIntOrNull()
        val callsign = record[CALLSIGN].trim()
        if (id == null || id !in DmrLimits.DMR_IDS) {
            skipped("line ${record.recordNumber + 1}: '${record[RADIO_ID]}' is not a DMR ID")
            return null
        }
        if (callsign.isEmpty()) {
            skipped("line ${record.recordNumber + 1}: DMR ID $id has no callsign")
            return null
        }
        val name = listOf(record[FIRST_NAME], record[LAST_NAME]).map(String::trim).filter(String::isNotEmpty).joinToString(" ")
        return PrivateContact(
            dmrId = id,
            callsign = callsign.uppercase(),
            name = name.ifEmpty { null },
            city = record[CITY].trim().ifEmpty { null },
            region = record[STATE].trim().ifEmpty { null },
            country = record[COUNTRY].trim().ifEmpty { null },
        )
    }

    private fun key(text: String?): String = text?.trim()?.lowercase().orEmpty()

    companion object {
        const val ID = "source-radioid-contacts"
        private const val RADIO_ID = "RADIO_ID"
        private const val CALLSIGN = "CALLSIGN"
        private const val FIRST_NAME = "FIRST_NAME"
        private const val LAST_NAME = "LAST_NAME"
        private const val CITY = "CITY"
        private const val STATE = "STATE"
        private const val COUNTRY = "COUNTRY"
        private val COLUMNS = listOf(RADIO_ID, CALLSIGN, FIRST_NAME, LAST_NAME, CITY, STATE, COUNTRY)

        private val FORMAT: CSVFormat = CSVFormat.DEFAULT.builder()
            .setHeader().setSkipHeaderRecord(true).setIgnoreEmptyLines(true).setAllowMissingColumnNames(true).get()
    }
}
