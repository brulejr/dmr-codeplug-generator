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

package io.brulejr.plugins.source.csvimport

import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceRepeater
import io.brulejr.pluginapi.source.SourceSimplex
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment
import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVRecord
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Reads the CSV format of PLAN.md §6.4 into a [SourceBatch]. A bad row is reported through
 * `warn` with its line number and skipped; the whole file fails if no data rows remain to
 * read, a required column is missing, or more than [maxBadRowRatio] of the rows are bad.
 */
class CsvImportReader(private val maxBadRowRatio: Double) {

    fun read(input: InputStream, warn: (String, Int?) -> Unit): SourceBatch {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val reader = InputStreamReader(skipBom(input), decoder)
        val format = CSVFormat.DEFAULT.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .setTrim(true)
            .setIgnoreEmptyLines(true)
            .setAllowMissingColumnNames(true)
            .get()
        try {
            format.parse(reader).use { parser ->
                val columns = parser.headerNames.map { it.trim().lowercase() }
                val missing = REQUIRED.filterNot { it in columns }
                require(missing.isEmpty()) { "the file has no ${missing.joinToString(", ")} column; the header row must name the columns" }
                columns.filterNot { it in COLUMNS || it.isEmpty() }.distinct().forEach { warn("unknown column '$it' ignored", 1) }
                val rows = Rows(columns)
                var line = 1
                for (record in parser) {
                    // The line on which the record starts: the parser has already read past its end.
                    val start = line + 1
                    line = parser.currentLineNumber.toInt()
                    rows.add(record, start, warn)
                }
                require(rows.total > 0) { "the file has no data rows" }
                require(rows.bad <= rows.total * maxBadRowRatio) {
                    "${rows.bad} of ${rows.total} rows are bad, more than ${(maxBadRowRatio * 100).toInt()}%; nothing was imported"
                }
                return rows.batch()
            }
        } catch (e: CharacterCodingException) {
            throw IllegalArgumentException("the file is not UTF-8 text", e)
        } catch (e: java.io.UncheckedIOException) {
            if (e.cause is CharacterCodingException) throw IllegalArgumentException("the file is not UTF-8 text", e)
            throw e
        }
    }

    /** Collects good rows and counts bad ones. */
    private class Rows(private val columns: List<String>) {
        var total = 0
        var bad = 0
        private val keys = mutableMapOf<String, Int>()
        private val repeaters = mutableListOf<SourceRepeater>()
        private val simplex = mutableListOf<SourceSimplex>()
        private val talkgroups = linkedSetOf<SourceTalkgroup>()
        private val assignments = mutableListOf<SourceTalkgroupAssignment>()

        fun add(record: CSVRecord, line: Int, warn: (String, Int?) -> Unit) {
            total++
            val values = columns.withIndex()
                .filter { (i, name) -> name.isNotEmpty() && i < record.size() }
                .associate { (i, name) -> name to record[i].trim() }
                .filterValues { it.isNotEmpty() }
            try {
                when (val kind = values["kind"]?.lowercase()) {
                    "repeater" -> addRepeater(values, line)
                    "simplex" -> addSimplex(values, line)
                    else -> throw IllegalArgumentException("kind '${kind ?: ""}' must be repeater or simplex")
                }
            } catch (e: IllegalArgumentException) {
                bad++
                warn("skipped: ${e.message}", line)
            }
        }

        fun batch() = SourceBatch(repeaters, simplex, talkgroups.toList(), assignments)

        private fun addRepeater(v: Map<String, String>, line: Int) {
            val name = required(v, "name")
            val callsign = v["callsign"]?.uppercase()
            val rxHz = parseMhz("rx_mhz", required(v, "rx_mhz"))
            val txHz = v["tx_mhz"]?.let { parseMhz("tx_mhz", it) } ?: rxHz
            val mode = mode(v, RepeaterMode.entries.map { it.name }).let { RepeaterMode.valueOf(it) }
            val colorCode = colorCode(v, mode != RepeaterMode.FM)
            val network = v["network"]
            val plan = v["talkgroups"]?.let { text ->
                require(mode != RepeaterMode.FM) { "an FM repeater has no talkgroups" }
                requireNotNull(network) { "talkgroups need a network column value" }
                parseTalkgroupPlan(text)
            }.orEmpty()
            val key = v["key"] ?: "${callsign ?: name}-$rxHz-$txHz"
            val repeater = SourceRepeater(
                nativeKey = key,
                callsign = callsign,
                name = name,
                rxHz = rxHz,
                txHz = txHz,
                mode = mode,
                colorCode = colorCode,
                rxTone = parseTone("ctcss_rx", v["ctcss_rx"], "dcs_rx", v["dcs_rx"]),
                txTone = parseTone("ctcss_tx", v["ctcss_tx"], "dcs_tx", v["dcs_tx"]),
                location = parseLocation(v["lat"], v["lon"]),
                city = v["city"],
                region = v["region"],
                country = v["country"]?.let { parseCountry(it) },
                network = network,
            )
            claim(key, line)
            repeaters += repeater
            plan.forEach { (slot, tg) ->
                talkgroups += SourceTalkgroup(network!!, tg)
                assignments += SourceTalkgroupAssignment(key, network, tg, slot)
            }
        }

        private fun addSimplex(v: Map<String, String>, line: Int) {
            val name = required(v, "name")
            val freqHz = parseMhz("rx_mhz", required(v, "rx_mhz"))
            v["tx_mhz"]?.let { require(parseMhz("tx_mhz", it) == freqHz) { "a simplex channel's tx_mhz must equal rx_mhz" } }
            require(v["talkgroups"] == null) { "a simplex channel has no talkgroup plan" }
            val mode = mode(v, SimplexMode.entries.map { it.name }).let { SimplexMode.valueOf(it) }
            val key = v["key"] ?: "$name-$freqHz"
            val channel = SourceSimplex(
                nativeKey = key,
                name = name,
                freqHz = freqHz,
                mode = mode,
                colorCode = colorCode(v, mode == SimplexMode.DMR),
                rxTone = parseTone("ctcss_rx", v["ctcss_rx"], "dcs_rx", v["dcs_rx"]),
                txTone = parseTone("ctcss_tx", v["ctcss_tx"], "dcs_tx", v["dcs_tx"]),
            )
            claim(key, line)
            simplex += channel
        }

        /** Called only once a row has passed every check, so a bad row never takes a key. */
        private fun claim(key: String, line: Int) {
            val first = keys[key]
            require(first == null) { "key '$key' repeats line $first" }
            keys[key] = line
        }

        private fun required(v: Map<String, String>, column: String): String =
            v[column] ?: throw IllegalArgumentException("$column is required")

        private fun mode(v: Map<String, String>, allowed: List<String>): String {
            val mode = required(v, "mode").uppercase()
            require(mode in allowed) { "mode '$mode' must be one of ${allowed.joinToString(", ")}" }
            return mode
        }

        private fun colorCode(v: Map<String, String>, digital: Boolean): Int? {
            val text = v["color_code"]
            if (digital) return parseColorCode(text ?: throw IllegalArgumentException("color_code is required for DMR"))
            return text?.let { parseColorCode(it) }
        }
    }

    companion object {
        private val REQUIRED = listOf("kind", "name", "rx_mhz", "mode")

        /** Every column the format knows (PLAN.md §6.4). */
        val COLUMNS = listOf(
            "kind", "name", "callsign", "rx_mhz", "tx_mhz", "mode", "color_code",
            "ctcss_tx", "ctcss_rx", "dcs_tx", "dcs_rx", "lat", "lon", "city", "region", "country",
            "network", "talkgroups", "key",
        )

        private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

        /** Spreadsheet programs often start UTF-8 files with a byte order mark. */
        private fun skipBom(input: InputStream): InputStream {
            val buffered = BufferedInputStream(input)
            buffered.mark(BOM.size)
            val head = buffered.readNBytes(BOM.size)
            if (!head.contentEquals(BOM)) buffered.reset()
            return buffered
        }
    }
}
