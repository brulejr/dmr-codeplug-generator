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

package io.brulejr.plugins.source.anytoneimport

import io.brulejr.pluginapi.codeplug.CodeplugChannel
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVRecord
import org.apache.commons.csv.DuplicateHeaderMode
import java.io.IOException
import java.io.StringReader
import java.math.BigDecimal

/**
 * Reads the channels of an AnyTone CPS CSV export (ADR-0041), in the GD-168 layout of
 * ADR-0033 and close variants: columns are found by their header names. `Channel.CSV` is
 * required; `Zone.CSV` places channels in zones (members by channel name, separated by `|`),
 * and `TalkGroups.CSV` gives each contact name its number and call type. A channel appears
 * once per zone that lists it, and once with no zone when none does. RX group lists and the
 * other files are not read: a channel's talkgroup plan entry is its contact (ADR-0021).
 */
class AnytoneCsvReader {

    fun read(export: AnytoneExport, warn: (String, Int?) -> Unit): List<CodeplugChannel> {
        val channelText = export[CHANNELS] ?: throw IllegalArgumentException("the ZIP has no $CHANNELS; is it a CPS export folder?")
        val talkgroups = talkgroups(export[TALKGROUPS], warn)
        val zones = zones(export[ZONES])
        val rows = records(CHANNELS, channelText)
        val header = rows.header
        listOf(NAME, RX, TX, TYPE).forEach { column ->
            require(column in header) { "$CHANNELS has no '$column' column; is it an AnyTone CPS export?" }
        }

        var mixed = 0
        val unknownContacts = linkedSetOf<String>()
        val channels = mutableListOf<CodeplugChannel>()
        for (record in rows.records) {
            val line = record.recordNumber.toInt() + 1
            val name = record.field(NAME)?.takeIf { it.isNotEmpty() } ?: "(unnamed)"
            val type = record.field(TYPE).orEmpty()
            if (type.contains('+')) mixed++
            val digital = when {
                type.startsWith("D", ignoreCase = true) -> true
                type.startsWith("A", ignoreCase = true) -> false
                else -> null.also { warn("$name: channel type '$type' is neither digital nor analog; skipped", line) }
            } ?: continue
            val channel = try {
                val rx = hertz(RX, record.field(RX))
                val tx = hertz(TX, record.field(TX))
                if (digital) {
                    val contactName = record.field(CONTACT)?.takeUnless { it.isEmpty() || it.equals("None", ignoreCase = true) }
                    val talkgroup = contactName?.let { talkgroups[it.lowercase()] }
                    if (contactName != null && talkgroup == null && talkgroups.isNotEmpty()) unknownContacts += contactName
                    CodeplugChannel(
                        zone = "",
                        name = name,
                        rxHz = rx,
                        txHz = tx,
                        digital = true,
                        timeslot = when (record.field(SLOT)) { "1" -> Timeslot.TS1; "2" -> Timeslot.TS2; else -> null },
                        colorCode = record.field(COLOR_CODE)?.toIntOrNull()?.takeIf { it in 0..15 },
                        contactName = contactName,
                        contactNumber = talkgroup?.number,
                        contactIsGroup = talkgroup?.group ?: (record.field(CALL_TYPE)?.equals(GROUP_CALL, ignoreCase = true) ?: true),
                        line = line,
                    )
                } else {
                    CodeplugChannel(
                        zone = "",
                        name = name,
                        rxHz = rx,
                        txHz = tx,
                        digital = false,
                        rxTone = tone(DECODE, record.field(DECODE)),
                        txTone = tone(ENCODE, record.field(ENCODE)),
                        line = line,
                    )
                }
            } catch (e: IllegalArgumentException) {
                null.also { warn("$name skipped: ${e.message}", line) }
            } ?: continue
            val inZones = zones[name.lowercase()].orEmpty().ifEmpty { listOf("") }
            inZones.forEach { zone -> channels += channel.copy(zone = zone) }
        }
        if (mixed > 0) warn("$mixed mixed analog and digital channels were read by the mode they transmit in", null)
        if (unknownContacts.isNotEmpty()) {
            warn("contacts not in $TALKGROUPS have no number and add nothing to a plan: ${unknownContacts.joinToString(", ")}", null)
        }
        if (export[TALKGROUPS] == null && channels.any { it.digital }) {
            warn("the ZIP has no $TALKGROUPS, so digital channels' contacts have no numbers and there are no talkgroup plans", null)
        }
        return channels
    }

    private class Talkgroup(val number: Int, val group: Boolean)

    private class Rows(val header: Set<String>, val records: List<CSVRecord>)

    /** Contact names, in lower case, to their numbers and call types. */
    private fun talkgroups(text: String?, warn: (String, Int?) -> Unit): Map<String, Talkgroup> {
        text ?: return emptyMap()
        val rows = records(TALKGROUPS, text)
        if (TG_NAME !in rows.header || TG_NUMBER !in rows.header) {
            warn("$TALKGROUPS has no '$TG_NAME' and '$TG_NUMBER' columns; it was not read", null)
            return emptyMap()
        }
        return buildMap {
            rows.records.forEach { record ->
                val name = record.field(TG_NAME)?.takeIf { it.isNotEmpty() } ?: return@forEach
                val number = record.field(TG_NUMBER)?.toIntOrNull()?.takeIf { it > 0 }
                    ?: return@forEach warn("talkgroup $name has no number; skipped", record.recordNumber.toInt() + 1)
                putIfAbsent(name.lowercase(), Talkgroup(number, record.field(TG_CALL_TYPE)?.equals(GROUP_CALL, ignoreCase = true) ?: true))
            }
        }
    }

    /** Channel names, in lower case, to the zones that list them, in file order. */
    private fun zones(text: String?): Map<String, List<String>> {
        text ?: return emptyMap()
        val rows = records(ZONES, text)
        if (ZONE_NAME !in rows.header || ZONE_MEMBERS !in rows.header) return emptyMap()
        val byChannel = linkedMapOf<String, MutableList<String>>()
        rows.records.forEach { record ->
            val zone = record.field(ZONE_NAME)?.takeIf { it.isNotEmpty() } ?: return@forEach
            record.field(ZONE_MEMBERS).orEmpty().split('|').map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { member ->
                byChannel.getOrPut(member.lowercase()) { mutableListOf() } += zone
            }
        }
        return byChannel
    }

    private fun records(file: String, text: String): Rows = try {
        val parser = FORMAT.parse(StringReader(text))
        Rows(parser.headerNames.map { it.trim() }.toSet(), parser.records)
    } catch (e: IOException) {
        throw IllegalArgumentException("$file is not readable CSV: ${e.message}")
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("$file is not readable CSV: ${e.message}")
    } catch (e: IllegalStateException) {
        throw IllegalArgumentException("$file is not readable CSV: ${e.message}")
    }

    private fun CSVRecord.field(column: String): String? = if (isMapped(column)) get(column)?.trim() else null

    companion object {
        const val CHANNELS = "Channel.CSV"
        const val ZONES = "Zone.CSV"
        const val TALKGROUPS = "TalkGroups.CSV"

        /** The files the reader uses; the import unpacks only these. */
        val FILES = setOf(CHANNELS, ZONES, TALKGROUPS)

        private const val NAME = "Channel Name"
        private const val RX = "Receive Frequency"
        private const val TX = "Transmit Frequency"
        private const val TYPE = "Channel Type"
        private const val DECODE = "CTCSS/DCS Decode"
        private const val ENCODE = "CTCSS/DCS Encode"
        private const val CONTACT = "Contact"
        private const val CALL_TYPE = "Contact Call Type"
        private const val COLOR_CODE = "RX Color Code"
        private const val SLOT = "Slot"
        private const val ZONE_NAME = "Zone Name"
        private const val ZONE_MEMBERS = "Zone Channel Member"
        private const val TG_NUMBER = "Radio ID"
        private const val TG_NAME = "Name"
        private const val TG_CALL_TYPE = "Call Type"
        private const val GROUP_CALL = "Group Call"

        private val FORMAT: CSVFormat = CSVFormat.DEFAULT.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .setTrim(true)
            .setIgnoreEmptyLines(true)
            .setAllowMissingColumnNames(true)
            .setDuplicateHeaderMode(DuplicateHeaderMode.ALLOW_ALL)
            .get()

        private val FREQUENCY = Regex("^(\\d{1,4}(?:\\.\\d{1,7})?)$")
        private val CTCSS = Regex("^(\\d{2,3}(?:\\.\\d)?)$")
        private val DCS = Regex("^D([0-7]{3})([NI])$", RegexOption.IGNORE_CASE)

        /** A frequency in MHz as the CPS writes it: `448.57500`. */
        fun hertz(field: String, text: String?): Long {
            val match = FREQUENCY.matchEntire(text.orEmpty())
                ?: throw IllegalArgumentException("$field '${text.orEmpty()}' is not a frequency in MHz such as 448.57500")
            val hz = BigDecimal(match.groupValues[1]).movePointRight(6).toLong()
            require(hz > 0) { "$field must be positive" }
            return hz
        }

        /** `Off` or blank for none, `88.5` for CTCSS, `D023N` or, inverted, `D023I` for DCS. */
        fun tone(field: String, text: String?): Tone? {
            val value = text?.trim().orEmpty()
            if (value.isEmpty() || value.equals("Off", ignoreCase = true)) return null
            CTCSS.matchEntire(value)?.let { return Tone.Ctcss(BigDecimal(it.groupValues[1]).movePointRight(1).toInt()) }
            DCS.matchEntire(value)?.let { return Tone.Dcs(it.groupValues[1].toInt(), it.groupValues[2].equals("I", ignoreCase = true)) }
            throw IllegalArgumentException("$field '$value' is not a tone such as 88.5, D023N or Off")
        }
    }
}
