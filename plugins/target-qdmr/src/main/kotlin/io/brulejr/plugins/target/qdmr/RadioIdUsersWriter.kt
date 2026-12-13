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

package io.brulejr.plugins.target.qdmr

import io.brulejr.pluginapi.ir.PrivateContact
import java.io.OutputStream

/**
 * Writes contacts in the columns of RadioID.net's `user.csv`, the file the RadioFoundry Codeplug
 * Editor's DMR ID Database tab imports (ADR-0031). Fields holding a comma, a quote or a line
 * break are quoted; line breaks become spaces, as the editor reads one record per line.
 */
class RadioIdUsersWriter {

    /**
     * Writes every contact of [contacts] to [out] and returns how many. Writes nothing and
     * returns 0 when there are none, so the caller can skip the file.
     */
    fun write(contacts: Iterator<PrivateContact>, out: () -> OutputStream): Int {
        if (!contacts.hasNext()) return 0
        var count = 0
        out().bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(HEADER)
            writer.write("\n")
            while (contacts.hasNext()) {
                val contact = contacts.next()
                val fields = listOf(
                    contact.dmrId.toString(), contact.callsign, contact.name, null,
                    contact.city, contact.region, contact.country,
                )
                writer.write(fields.joinToString(",") { field(it.orEmpty()) })
                writer.write("\n")
                count++
            }
        }
        return count
    }

    companion object {
        const val HEADER = "RADIO_ID,CALLSIGN,FIRST_NAME,LAST_NAME,CITY,STATE,COUNTRY"

        /** [value] as one CSV field: on one line, quoted when it holds a comma or a quote. */
        fun field(value: String): String {
            val line = value.replace(Regex("[\\r\\n]+"), " ")
            return if (line.contains(',') || line.contains('"')) "\"" + line.replace("\"", "\"\"") + "\"" else line
        }
    }
}
