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

package io.brulejr.plugins.target.dm32uvcps

import io.brulejr.pluginapi.ir.PrivateContact
import java.io.OutputStream

/**
 * Streams DMR contacts into the CPS's digital contacts CSV, one row at a time, so a list of
 * 50,000 is never held in memory. Field lengths are the radio's (qdmr's DM-32UV call-sign
 * database): callsign 8, the others 16. The CPS calls the callsign column "Repeater".
 */
class Dm32uvContactsWriter {

    /** Writes the file only when there is a contact, and returns how many were written. */
    fun write(contacts: Iterator<PrivateContact>, out: () -> OutputStream): Int {
        if (!contacts.hasNext()) return 0
        var count = 0
        out().bufferedWriter(Charsets.US_ASCII).use { writer ->
            writer.write(HEADER)
            writer.write("\n")
            while (contacts.hasNext()) {
                val contact = contacts.next()
                count++
                writer.write(
                    listOf(
                        count.toString(),
                        contact.dmrId.toString(),
                        CpsText.clean(contact.callsign, CALLSIGN_LENGTH),
                        CpsText.clean(contact.name, FIELD_LENGTH),
                        CpsText.clean(contact.city, FIELD_LENGTH),
                        CpsText.clean(contact.region, FIELD_LENGTH),
                        CpsText.clean(contact.country, FIELD_LENGTH),
                        "",
                        "Private Call",
                        "0",
                    ).joinToString(","),
                )
                writer.write("\n")
            }
        }
        return count
    }

    companion object {
        const val FILE = "csvcontacts.csv"
        const val HEADER = "No.,ID,Repeater,Name,City,Province,Country,Remark,Type,Alert Call"
        private const val CALLSIGN_LENGTH = 8
        private const val FIELD_LENGTH = 16
    }
}
