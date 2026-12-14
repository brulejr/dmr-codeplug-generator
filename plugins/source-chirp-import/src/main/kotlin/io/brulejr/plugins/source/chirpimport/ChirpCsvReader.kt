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

package io.brulejr.plugins.source.chirpimport

import io.brulejr.pluginapi.codeplug.CodeplugChannel
import io.brulejr.pluginapi.radio.Tone
import org.apache.commons.csv.CSVFormat
import org.apache.commons.csv.CSVRecord
import java.io.IOException
import java.io.StringReader
import java.math.BigDecimal

/**
 * Reads the channels of a CHIRP CSV export (ADR-0041), analog only. `Duplex` `+` or `-` with
 * `Offset`, or `split` with `Offset` as the transmit frequency, gives a repeater; blank gives a
 * simplex channel. `Tone`, `TSQL`, `DTCS` and `Cross` (with `CrossMode`) set the tones. `FM` and
 * `NFM` are read; other modes, `Duplex` `off` (receive only) and other tone modes are skipped
 * with a warning. CHIRP has no zones, so every channel has none.
 */
class ChirpCsvReader {

    fun read(text: String, warn: (String, Int?) -> Unit): List<CodeplugChannel> {
        val parser = try {
            FORMAT.parse(StringReader(text))
        } catch (e: IOException) {
            throw IllegalArgumentException("the file is not readable CSV: ${e.message}")
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("the file is not readable CSV: ${e.message}")
        }
        val header = parser.headerNames.map { it.trim() }.toSet()
        listOf(FREQUENCY, DUPLEX, OFFSET, MODE).forEach { column ->
            require(column in header) { "the file has no '$column' column; is it a CHIRP CSV export?" }
        }
        val records = try {
            parser.records
        } catch (e: IllegalStateException) {
            throw IllegalArgumentException("the file is not readable CSV: ${e.message}")
        }

        val skippedModes = linkedMapOf<String, Int>()
        val channels = mutableListOf<CodeplugChannel>()
        for (record in records) {
            val line = record.recordNumber.toInt() + 1
            val frequencyText = record.field(FREQUENCY)
            if (frequencyText.isNullOrEmpty()) continue
            val name = record.field(NAME)?.takeIf { it.isNotEmpty() } ?: "$frequencyText MHz"
            val mode = record.field(MODE).orEmpty()
            if (mode !in ANALOG_MODES) {
                skippedModes.merge(mode.ifEmpty { "(none)" }, 1, Int::plus)
                continue
            }
            val channel = try {
                val rx = hertz(FREQUENCY, frequencyText)
                val offset = record.field(OFFSET)
                val tx = when (val duplex = record.field(DUPLEX).orEmpty()) {
                    "" -> rx
                    "+" -> rx + hertz(OFFSET, offset)
                    "-" -> rx - hertz(OFFSET, offset)
                    "split" -> hertz(OFFSET, offset)
                    "off" -> throw IllegalArgumentException("it is receive only (Duplex off)")
                    else -> throw IllegalArgumentException("Duplex '$duplex' is not +, -, split, off or blank")
                }
                require(tx > 0) { "its transmit frequency is not positive" }
                val (txTone, rxTone) = tones(record)
                CodeplugChannel(zone = "", name = name, rxHz = rx, txHz = tx, digital = false, txTone = txTone, rxTone = rxTone, line = line)
            } catch (e: IllegalArgumentException) {
                null.also { warn("$name skipped: ${e.message}", line) }
            } ?: continue
            channels += channel
        }
        skippedModes.forEach { (mode, count) -> warn("$count channels in mode $mode were skipped; only FM and NFM are read", null) }
        return channels
    }

    /** The transmit and receive tones a row's tone mode gives. */
    private fun tones(record: CSVRecord): Pair<Tone?, Tone?> {
        val polarity = record.field(DTCS_POLARITY)?.uppercase()?.takeIf { it.length == 2 } ?: "NN"
        val toneFreq by lazy { ctcss(R_TONE, record.field(R_TONE)) }
        val ctoneFreq by lazy { ctcss(C_TONE, record.field(C_TONE)) }
        val txDcs by lazy { dcs(DTCS_CODE, record.field(DTCS_CODE), polarity[0]) }
        val rxDcs by lazy { dcs(RX_DTCS_CODE, record.field(RX_DTCS_CODE) ?: record.field(DTCS_CODE), polarity[1]) }
        return when (val mode = record.field(TONE).orEmpty()) {
            "" -> null to null
            "Tone" -> toneFreq to null
            "TSQL" -> ctoneFreq to ctoneFreq
            "DTCS" -> txDcs to dcs(DTCS_CODE, record.field(DTCS_CODE), polarity[1])
            "Cross" -> {
                val cross = record.field(CROSS_MODE).orEmpty()
                val (tx, rx) = cross.split("->", limit = 2).let { it.getOrNull(0).orEmpty() to it.getOrNull(1) }
                require(rx != null) { "CrossMode '$cross' is not one such as Tone->Tone" }
                val txTone = when (tx) { "" -> null; "Tone" -> toneFreq; "DTCS" -> txDcs; else -> throw IllegalArgumentException("CrossMode '$cross' is not supported") }
                val rxTone = when (rx) { "" -> null; "Tone" -> ctoneFreq; "DTCS" -> rxDcs; else -> throw IllegalArgumentException("CrossMode '$cross' is not supported") }
                txTone to rxTone
            }
            else -> throw IllegalArgumentException("tone mode '$mode' is not supported; only Tone, TSQL, DTCS and Cross are")
        }
    }

    private fun CSVRecord.field(column: String): String? = if (isMapped(column)) get(column)?.trim() else null

    companion object {
        private const val NAME = "Name"
        private const val FREQUENCY = "Frequency"
        private const val DUPLEX = "Duplex"
        private const val OFFSET = "Offset"
        private const val TONE = "Tone"
        private const val R_TONE = "rToneFreq"
        private const val C_TONE = "cToneFreq"
        private const val DTCS_CODE = "DtcsCode"
        private const val DTCS_POLARITY = "DtcsPolarity"
        private const val RX_DTCS_CODE = "RxDtcsCode"
        private const val CROSS_MODE = "CrossMode"
        private const val MODE = "Mode"
        private val ANALOG_MODES = setOf("FM", "NFM")

        private val FORMAT: CSVFormat = CSVFormat.DEFAULT.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .setTrim(true)
            .setIgnoreEmptyLines(true)
            .setAllowMissingColumnNames(true)
            .get()

        private val MHZ = Regex("^(\\d{1,4}(?:\\.\\d{1,7})?)$")
        private val CTCSS = Regex("^(\\d{2,3}(?:\\.\\d)?)$")
        private val DCS = Regex("^([0-7]{3})$")

        /** A frequency or offset in MHz as CHIRP writes it: `146.940000`. */
        fun hertz(field: String, text: String?): Long {
            val match = MHZ.matchEntire(text?.trim().orEmpty())
                ?: throw IllegalArgumentException("$field '${text.orEmpty()}' is not a frequency in MHz such as 146.940000")
            val hz = BigDecimal(match.groupValues[1]).movePointRight(6).toLong()
            require(hz > 0) { "$field must be positive" }
            return hz
        }

        /** A CTCSS tone in Hz: `88.5`. */
        fun ctcss(field: String, text: String?): Tone {
            val match = CTCSS.matchEntire(text?.trim().orEmpty())
                ?: throw IllegalArgumentException("$field '${text.orEmpty()}' is not a CTCSS tone such as 88.5")
            return Tone.Ctcss(BigDecimal(match.groupValues[1]).movePointRight(1).toInt())
        }

        /** A DCS code, `023`, with its polarity: `N` normal, `R` reversed (inverted). */
        fun dcs(field: String, text: String?, polarity: Char): Tone {
            val match = DCS.matchEntire(text?.trim().orEmpty())
                ?: throw IllegalArgumentException("$field '${text.orEmpty()}' is not a DCS code such as 023")
            return Tone.Dcs(match.groupValues[1].toInt(), polarity == 'R')
        }
    }
}
