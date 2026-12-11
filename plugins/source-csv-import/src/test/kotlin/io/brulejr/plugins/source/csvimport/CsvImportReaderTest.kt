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

import io.brulejr.pluginapi.radio.GeoPoint
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** Step 1b: the CSV format of PLAN.md §6.4, and its bad-row handling. */
class CsvImportReaderTest {

    private val warnings = mutableListOf<Pair<Int?, String>>()

    private fun read(csv: String, ratio: Double = 0.2): SourceBatch =
        CsvImportReader(ratio).read(csv.trimIndent().byteInputStream()) { message, line -> warnings += line to message }

    private fun read(bytes: ByteArray): SourceBatch =
        CsvImportReader(0.2).read(bytes.inputStream()) { message, line -> warnings += line to message }

    @Nested
    inner class GoodRows {

        @Test
        fun `a DMR repeater with every column`() {
            val batch = read(
                """
                kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,lat,lon,city,region,country,network,talkgroups,key
                repeater,Hilltop,n0call,442.1,447.1,DMR,1,42.36,-71.06,Testville,MA,us,BrandMeister,TS1:91;TS2:3100,hill-1
                """,
            )
            val r = batch.repeaters.single()
            r.nativeKey shouldBe "hill-1"
            r.callsign shouldBe "N0CALL"
            r.name shouldBe "Hilltop"
            r.rxHz shouldBe 442_100_000
            r.txHz shouldBe 447_100_000
            r.mode shouldBe RepeaterMode.DMR
            r.colorCode shouldBe 1
            r.location shouldBe GeoPoint(42.36, -71.06)
            r.city shouldBe "Testville"
            r.country shouldBe "US"
            r.network shouldBe "BrandMeister"
            batch.talkgroups shouldContainExactly listOf(SourceTalkgroup("BrandMeister", 91), SourceTalkgroup("BrandMeister", 3100))
            batch.assignments shouldContainExactly listOf(
                SourceTalkgroupAssignment("hill-1", "BrandMeister", 91, Timeslot.TS1),
                SourceTalkgroupAssignment("hill-1", "BrandMeister", 3100, Timeslot.TS2),
            )
            warnings.shouldBeEmpty()
        }

        @Test
        fun `an FM repeater, tx defaulting to rx, tones, default key, columns in any order and case`() {
            val batch = read(
                """
                Mode,RX_MHz,Name,Kind,Callsign,ctcss_tx,dcs_rx
                fm,146.52,Valley,repeater,N0CALL,100.0,023
                """,
            )
            val r = batch.repeaters.single()
            r.txHz shouldBe 146_520_000
            r.txTone shouldBe Tone.Ctcss(1000)
            r.rxTone shouldBe Tone.Dcs(23, inverted = false)
            r.nativeKey shouldBe "N0CALL-146520000-146520000"
            r.colorCode shouldBe null
        }

        @Test
        fun `simplex channels, with a byte order mark and a quoted name`() {
            val csv = "kind,name,rx_mhz,mode,color_code,dcs_tx\n" +
                "simplex,\"Simplex, calling\",146.520000,FM,,D023I\n" +
                "simplex,DMR Simplex,441.0,DMR,1,\n"
            val batch = read(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + csv.toByteArray())
            batch.simplex shouldHaveSize 2
            batch.simplex[0].name shouldBe "Simplex, calling"
            batch.simplex[0].mode shouldBe SimplexMode.FM
            batch.simplex[0].txTone shouldBe Tone.Dcs(23, inverted = true)
            batch.simplex[0].nativeKey shouldBe "Simplex, calling-146520000"
            batch.simplex[1].colorCode shouldBe 1
        }

        @Test
        fun `a repeater without a callsign is keyed by its name`() {
            val r = read(
                """
                kind,name,callsign,rx_mhz,tx_mhz,mode,color_code
                repeater,Burke UHF,,449.125,444.125,DMR,5
                """,
            ).repeaters.single()
            r.callsign shouldBe null
            r.nativeKey shouldBe "Burke UHF-449125000-444125000"
            warnings.shouldBeEmpty()
        }

        @Test
        fun `an unknown column is a warning on the header line, not an error`() {
            read(
                """
                kind,name,rx_mhz,mode,notes
                simplex,Calling,146.52,FM,whatever
                """,
            ).simplex shouldHaveSize 1
            warnings shouldContainExactly listOf(1 to "unknown column 'notes' ignored")
        }
    }

    @Nested
    inner class BadRows {

        private val header = "kind,name,callsign,rx_mhz,tx_mhz,mode,color_code,ctcss_tx,dcs_tx,network,talkgroups\n"
        /** Good rows, each with its own frequency and so its own key. */
        private fun good(n: Int) = (1..n).joinToString("") { "repeater,Good,N0CALL,442.$it,447.$it,DMR,1,,,BrandMeister,TS1:91\n" }

        private fun oneBad(row: String): String {
            read(header + good(4) + row, ratio = 0.2).repeaters shouldHaveSize 4
            return warnings.single().also { it.first shouldBe 6 }.second
        }

        @Test
        fun `each problem skips the row with its line number`() {
            oneBad("tower,X,N0CALL,442.1,447.1,DMR,1,,,,\n") shouldContain "kind 'tower'"
            warnings.clear()
            oneBad("repeater,X,N0CALL,442.1234567,447.1,DMR,1,,,,\n") shouldContain "up to 6 decimals"
            warnings.clear()
            oneBad("repeater,X,N0CALL,443.2,448.2,DMR,,,,,\n") shouldContain "color_code is required"
            warnings.clear()
            oneBad("repeater,X,N0CALL,443.2,448.2,DMR,16,,,,\n") shouldContain "not 0 to 15"
            warnings.clear()
            oneBad("repeater,X,N0CALL,443.2,448.2,FM,,100.0,D023N,,\n") shouldContain "cannot both be set"
            warnings.clear()
            oneBad("repeater,X,N0CALL,443.2,448.2,DMR,1,,,,TS1:91\n") shouldContain "need a network"
            warnings.clear()
            oneBad("repeater,X,N0CALL,443.2,448.2,DMR,1,,,BrandMeister,TS3:91\n") shouldContain "slot plan"
            warnings.clear()
            oneBad("simplex,X,,446.0,,MIXED,1,,,,\n") shouldContain "must be one of DMR, FM"
            warnings.clear()
            oneBad("repeater,X,N0CALL,443.2,448.2,FM,,40.0,,,\n") shouldContain "outside 67.0 to 254.1"
        }

        @Test
        fun `a bad row does not take its key from a later good row`() {
            read(header + "repeater,X,N0CALL,442.1,447.1,FM,,100.0,D023N,,\n" + good(4))
            warnings.single().first shouldBe 2
        }

        @Test
        fun `a repeated key is a bad row naming the first line`() {
            read(header + good(1) + "repeater,Copy,N0CALL,442.1,447.1,DMR,2,,,,\n", ratio = 0.5)
            warnings.single() shouldBe (3 to "skipped: key 'N0CALL-442100000-447100000' repeats line 2")
        }

        @Test
        fun `line numbers count lines, not records, after a quoted line break`() {
            read("kind,name,rx_mhz,mode\nsimplex,\"Two\nlines\",146.52,FM\nsimplex,Bad,146.5x,FM\n" + (1..8).joinToString("") { "simplex,A$it,146.4,FM\n" })
            warnings.single().first shouldBe 4
        }

        @Test
        fun `too many bad rows fail the whole file`() {
            val e = shouldThrow<IllegalArgumentException> { read(header + good(3) + "tower,X,,1,,,,,,,\n", ratio = 0.2) }
            e.message shouldBe "1 of 4 rows are bad, more than 20%; nothing was imported"
        }
    }

    @Nested
    inner class BadFiles {

        @Test
        fun `a missing required column`() {
            shouldThrow<IllegalArgumentException> { read("kind,name,rx_mhz\nsimplex,A,146.52\n") }
                .message shouldContain "no mode column"
        }

        @Test
        fun `a header without rows`() {
            shouldThrow<IllegalArgumentException> { read("kind,name,rx_mhz,mode\n\n") }.message shouldBe "the file has no data rows"
        }

        @Test
        fun `text that is not UTF-8`() {
            val latin1 = "kind,name,rx_mhz,mode\nsimplex,Café,146.52,FM\n".toByteArray(Charsets.ISO_8859_1)
            shouldThrow<IllegalArgumentException> { read(latin1) }.message shouldBe "the file is not UTF-8 text"
        }
    }
}
