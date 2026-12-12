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

import io.brulejr.pluginapi.source.ContactFilter
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.InputStream

/**
 * Step 2a: 300,000 made-up rows read in the `heapTest` task's small heap (48 MB). The file is
 * produced on the fly, so only streaming can pass: a list of every contact would not fit.
 */
@Tag("heap")
class RadioidContactsHeapTest {

    /** A made-up `user.csv` of [rows] rows, generated line by line. */
    private class GeneratedCsv(private val rows: Int) : InputStream() {
        private var row = -1
        private var line = ByteArray(0)
        private var pos = 0

        override fun read(): Int {
            if (pos == line.size) {
                if (row >= rows) return -1
                line = (
                    if (row < 0) "RADIO_ID,CALLSIGN,FIRST_NAME,LAST_NAME,CITY,STATE,COUNTRY\n"
                    else "${1_000_000 + row},N${row}CALL,First$row,Last$row,City ${row % 997},State ${row % 50},Country ${row % 3}\n"
                    ).toByteArray()
                pos = 0
                row++
            }
            return line[pos++].toInt() and 0xff
        }
    }

    @Test
    fun `300,000 contacts stream through a small heap`() {
        val plugin = RadioidContactsPlugin(RadioidContactsDatafill())
        val runtime = Runtime.getRuntime()
        runtime.maxMemory() shouldBe runtime.maxMemory().coerceAtMost(64L * 1024 * 1024)

        var count = 0
        var idSum = 0L
        GeneratedCsv(300_000).use { input ->
            plugin.read(input, ContactFilter()).forEach { count++; idSum += it.dmrId }
        }

        count shouldBe 300_000
        idSum shouldBe (0 until 300_000).sumOf { 1_000_000L + it }
        GeneratedCsv(300_000).use { input ->
            plugin.read(input, ContactFilter(countries = setOf("Country 1"))).count() shouldBe 100_000
        }
    }
}
