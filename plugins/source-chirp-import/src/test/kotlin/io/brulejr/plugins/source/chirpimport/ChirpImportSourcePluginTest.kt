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

import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourceHttp
import io.brulejr.pluginapi.source.SourceUpload
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.time.Instant

/** A made-up CHIRP export (ADR-0041) with every duplex and tone mode the import reads, and some it skips. */
class ChirpImportSourcePluginTest {
    private val plugin = ChirpImportSourcePlugin(ChirpImportDatafill())

    private class Context(private val text: String) : SourceContext {
        val warnings = mutableListOf<String>()
        override val params = ParameterValues(emptyMap())
        override val upload = object : SourceUpload {
            override val filename = "chirp.csv"
            override val contentType: String? = "text/csv"
            override fun open() = ByteArrayInputStream(text.toByteArray())
        }
        override val lastSuccessfulRun: Instant? = null
        override val http = SourceHttp { _, _ -> error("an import does not fetch") }
        override fun warn(message: String, line: Int?) {
            warnings += message
        }
    }

    private fun import(text: String): Pair<SourceBatch, List<String>> {
        val ctx = Context(text)
        return plugin.fetch(ctx) to ctx.warnings
    }

    private val madeUp = javaClass.getResource("/made-up-chirp.csv")!!.readText()

    @Test
    fun `a made-up export imports to FM repeaters and simplex channels with their tones`() {
        val (batch, _) = import(madeUp)

        val repeaters = batch.repeaters.associateBy { it.name }
        repeaters.keys shouldBe setOf("N1CALL Hill", "Valley", "Ridge Split", "Cross Town", "Listen Only")
        repeaters.values.map { it.mode }.toSet() shouldBe setOf(RepeaterMode.FM)
        repeaters.values.map { it.network }.toSet() shouldBe setOf(null)

        repeaters.getValue("N1CALL Hill").apply {
            rxHz shouldBe 146_940_000L
            txHz shouldBe 146_340_000L
            txTone shouldBe Tone.Ctcss(1000)
            rxTone shouldBe null
            callsign shouldBe "N1CALL"
        }
        repeaters.getValue("Valley").apply {
            txHz shouldBe 147_900_000L
            txTone shouldBe Tone.Ctcss(1230)
            rxTone shouldBe Tone.Ctcss(1230)
        }
        repeaters.getValue("Ridge Split").apply {
            rxHz shouldBe 442_500_000L
            txHz shouldBe 447_500_000L
            txTone shouldBe Tone.Dcs(754)
            rxTone shouldBe Tone.Dcs(754, inverted = true)
        }
        repeaters.getValue("Cross Town").apply {
            txTone shouldBe Tone.Ctcss(1000)
            rxTone shouldBe Tone.Dcs(165)
        }
        repeaters.getValue("Listen Only").apply {
            txTone shouldBe null
            rxTone shouldBe Tone.Ctcss(1318)
        }

        val simplex = batch.simplex.single()
        simplex.freqHz shouldBe 146_520_000L
        simplex.mode shouldBe SimplexMode.FM
        simplex.name shouldBe "2m Calling"
        batch.talkgroups.shouldBeEmpty()
        batch.assignments.shouldBeEmpty()
    }

    @Test
    fun `unsupported rows are skipped with a warning`() {
        val (_, warnings) = import(madeUp)

        warnings.single { it.startsWith("NOAA WX1") } shouldContain "receive only"
        warnings.single { it.startsWith("Odd Mode") } shouldContain "tone mode 'TSQL-R'"
        warnings.single { it.startsWith("Bad Freq") } shouldContain "not a frequency"
        warnings.single { it.contains("mode AM") } shouldContain "1 channels"
        warnings.single { it.contains("mode DV") } shouldContain "1 channels"
        warnings.size shouldBe 5
    }

    @Test
    fun `a file that is not a CHIRP export fails the run`() {
        shouldThrow<IllegalArgumentException> { import("No.,Channel Name,Receive Frequency\r\n1,x,146.52\r\n") }.message shouldContain "no 'Frequency' column"
        val header = madeUp.lineSequence().first()
        shouldThrow<IllegalArgumentException> { import("$header\n") }.message shouldContain "no channels to import"
    }

    @Test
    fun `frequencies and tones read in CHIRP's forms`() {
        ChirpCsvReader.hertz("f", "146.940000") shouldBe 146_940_000L
        ChirpCsvReader.hertz("f", "0.600000") shouldBe 600_000L
        ChirpCsvReader.ctcss("t", "67.0") shouldBe Tone.Ctcss(670)
        ChirpCsvReader.dcs("d", "023", 'R') shouldBe Tone.Dcs(23, inverted = true)
        shouldThrow<IllegalArgumentException> { ChirpCsvReader.dcs("d", "089", 'N') }.message shouldContain "not a DCS code"
    }
}
