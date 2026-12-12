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
import java.io.Writer

/**
 * qdmr's call-sign database file: RadioID's `users.json` layout (ADR-0025), written one
 * contact per line as the sequence is read, so the list is never held in memory. qdmr shows
 * `fname` and `surname` joined by a space, so the full name goes in `fname` and `surname`
 * stays empty.
 */
class CallsignDbWriter {

    /**
     * Writes every contact of [contacts] to [out] and returns how many. Writes nothing and
     * returns 0 when there are none, so the caller can skip the file.
     */
    fun write(contacts: Iterator<PrivateContact>, out: () -> OutputStream): Int {
        if (!contacts.hasNext()) return 0
        var count = 0
        out().bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write("{\"users\":[")
            while (contacts.hasNext()) {
                writer.write(if (count == 0) "\n" else ",\n")
                entry(writer, contacts.next())
                count++
            }
            writer.write("\n]}\n")
        }
        return count
    }

    private fun entry(writer: Writer, contact: PrivateContact) {
        writer.write("{\"id\":${contact.dmrId}")
        field(writer, "callsign", contact.callsign)
        field(writer, "fname", contact.name)
        field(writer, "surname", null)
        field(writer, "city", contact.city)
        field(writer, "state", contact.region)
        field(writer, "country", contact.country)
        field(writer, "remarks", null)
        writer.write("}")
    }

    private fun field(writer: Writer, name: String, value: String?) {
        writer.write(",\"$name\":")
        writer.write(string(value.orEmpty()))
    }

    companion object {
        /** [value] as a JSON string. */
        fun string(value: String): String = buildString(value.length + 2) {
            append('"')
            value.forEach { c ->
                when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c == '\n' -> append("\\n")
                    c == '\r' -> append("\\r")
                    c == '\t' -> append("\\t")
                    c < ' ' -> append("\\u%04x".format(c.code))
                    else -> append(c)
                }
            }
            append('"')
        }
    }
}
