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

package io.brulejr.plugins.target.anytonecps

import io.brulejr.pluginapi.ir.PrivateContact
import java.io.OutputStream

/**
 * Streams DMR contacts into the CPS's `DigitalContactList.CSV`, one row at a time, so a list of
 * hundreds of thousands is never held in memory (ADR-0033). The callsign is cut at 8
 * characters and the other fields at 16, the longest the CPS's own export holds.
 */
class AnytoneContactsWriter {

    /** Writes the file only when there is a contact, and returns how many were written. */
    fun write(contacts: Iterator<PrivateContact>, out: () -> OutputStream): Int {
        if (!contacts.hasNext()) return 0
        var count = 0
        out().bufferedWriter(Charsets.US_ASCII).use { writer ->
            writer.write(AnytoneText.row(HEADER))
            while (contacts.hasNext()) {
                val contact = contacts.next()
                count++
                writer.write(
                    AnytoneText.row(
                        listOf(
                            count.toString(),
                            contact.dmrId.toString(),
                            AnytoneText.clean(contact.callsign, CALLSIGN_LENGTH),
                            AnytoneText.clean(contact.name, FIELD_LENGTH),
                            AnytoneText.clean(contact.city, FIELD_LENGTH),
                            AnytoneText.clean(contact.region, FIELD_LENGTH),
                            AnytoneText.clean(contact.country, FIELD_LENGTH),
                            "",
                            "Private Call",
                            "None",
                        ),
                    ),
                )
            }
        }
        return count
    }

    companion object {
        const val FILE = "DigitalContactList.CSV"
        private val HEADER = listOf("No.", "Radio ID", "Callsign", "Name", "City", "State", "Country", "Remarks", "Call Type", "Call Alert")
        private const val CALLSIGN_LENGTH = 8
        private const val FIELD_LENGTH = 16
    }
}
