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

package io.brulejr.plugins.source.cpeditorimport

import io.brulejr.pluginapi.codeplug.CodeplugChannel
import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVRecord

/**
 * Reads CPEditor's CSV channel export: one row per channel and zone, with the contact's DMR
 * ID and type in the row itself.
 */
class CpeditorCsvReader {

    fun read(text: String, warn: (String, Int?) -> Unit): List<CodeplugChannel> {
        val format = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).setTrim(true).setIgnoreEmptyLines(true).get()
        val parser = format.parse(text.reader())
        val header = parser.headerMap.keys.associateBy { it.lowercase() }
        val missing = REQUIRED.filterNot { it.lowercase() in header }
        require(missing.isEmpty()) {
            "the file has no ${missing.joinToString(", ")} column; is it CPEditor's channel export?"
        }
        val channels = mutableListOf<CodeplugChannel>()
        parser.use {
            for (record in it) {
                val line = it.currentLineNumber.toInt()
                val zone = record.field(header, "Zone").orEmpty().ifBlank { "(no zone)" }
                val name = record.field(header, "Channel Name").orEmpty().ifBlank { "(unnamed)" }
                try {
                    channels += channel(record, header, zone, name, line)
                } catch (e: IllegalArgumentException) {
                    warn("$zone / $name skipped: ${e.message}", line)
                }
            }
        }
        return channels
    }

    private fun channel(record: CSVRecord, header: Map<String, String>, zone: String, name: String, line: Int): CodeplugChannel {
        fun f(column: String) = record.field(header, column)
        val digital = cpeDigital(f("Type"))
        val contactName = f("Default Contact")?.takeUnless { cpeNoContact(it) }
        return CodeplugChannel(
            zone = zone,
            name = name,
            rxHz = cpeHertz("Rx Frequency", f("Rx Frequency")),
            txHz = cpeHertz("Tx Frequency", f("Tx Frequency")),
            digital = digital,
            timeslot = if (digital) cpeTimeslot(f("Rx Timeslot")) else null,
            colorCode = if (digital) cpeColorCode(f("Rx CC")) else null,
            contactName = if (digital) contactName else null,
            contactNumber = if (digital && contactName != null) f("Contact DMR ID")?.toIntOrNull() else null,
            contactIsGroup = digital && contactName != null && f("Contact Type").equals("Group", ignoreCase = true),
            txTone = if (digital) null else cpeTone(f("Tx Tone Type"), f("Tx Tone")),
            rxTone = if (digital) null else cpeTone(f("Rx Tone Type"), f("Rx Tone")),
            line = line,
        )
    }

    private fun CSVRecord.field(header: Map<String, String>, column: String): String? =
        header[column.lowercase()]?.let { if (isSet(it)) get(it) else null }?.takeIf { it.isNotEmpty() }

    companion object {
        val REQUIRED = listOf("Zone", "Channel Name", "Rx Frequency", "Tx Frequency", "Type")
    }
}
