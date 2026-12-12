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

package io.brulejr.plugins.source.radioidrepeaters

import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.source.RepeaterStatus
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourceHttp
import io.brulejr.pluginapi.source.SourceResponse
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.net.URI
import java.time.Instant

/** A response in RadioID's `rptrs.json` format, with made-up repeaters and RadioID's usual oddities. */
class RadioidRepeatersPluginTest {
    private val plugin = RadioidRepeatersPlugin(RadioidRepeatersDatafill(url = "https://radioid.example.test/static/rptrs.json"))
    private val recorded = javaClass.getResource("/rptrs.json")!!.readBytes()

    private class Context(private val body: ByteArray, params: Map<String, Any> = emptyMap()) : SourceContext {
        val requests = mutableListOf<URI>()
        val warnings = mutableListOf<String>()
        override val params = ParameterValues(params)
        override val upload = null
        override val lastSuccessfulRun: Instant? = null
        override val http = SourceHttp { uri, _ ->
            requests += uri
            SourceResponse(200, emptyMap(), ByteArrayInputStream(body))
        }
        override fun warn(message: String, line: Int?) {
            warnings += message
        }
    }

    private fun us() = Context(recorded, mapOf(RadioidRepeatersPlugin.COUNTRIES to "United States"))

    @Test
    fun `repeaters are read with tx from the offset, places, network and status`() {
        val ctx = us()

        val batch = plugin.fetch(ctx)

        ctx.requests.single() shouldBe URI("https://radioid.example.test/static/rptrs.json")
        batch.repeaters.map { it.nativeKey } shouldContainExactly listOf("9100001", "9100002", "9100006")
        val first = batch.repeaters[0]
        first.callsign shouldBe "N0CALL"
        first.name shouldBe "Sampleton UHF DMR"
        first.rxHz shouldBe 444_125_000L
        first.txHz shouldBe 449_125_000L
        first.mode shouldBe RepeaterMode.DMR
        first.colorCode shouldBe 7
        first.city shouldBe "Sampleton"
        first.region shouldBe "Vermont"
        first.country shouldBe "US"
        first.network shouldBe "Brandmeister"
        first.status shouldBe RepeaterStatus.ON_AIR
        // Lower case, a comma decimal, and an offset in kHz.
        batch.repeaters[1].callsign shouldBe "N1CALL"
        batch.repeaters[1].txHz shouldBe 144_530_000L
        batch.repeaters[2].txHz shouldBe 146_340_000L
        ctx.warnings shouldContainExactlyInAnyOrder listOf(
            "repeater 9100002: talkgroup entry {\"talkgroup\":8802,\"description\":\"\",\"timeslot\":3,\"discovery\":0} is not a talkgroup on timeslot 1 or 2; left out",
            "repeater 9100003 (N2CALL): color code 293 is not 0 to 15; left out",
            "repeater 9100004 (N3CALL): 'null' is not an offset; left out",
        )
    }

    @Test
    fun `static talkgroups become the plan on the repeater's own network`() {
        val batch = plugin.fetch(us())

        batch.assignments shouldContainExactlyInAnyOrder listOf(
            SourceTalkgroupAssignment("9100001", "BrandMeister", 3150, Timeslot.TS1),
            SourceTalkgroupAssignment("9100001", "BrandMeister", 9, Timeslot.TS2),
            SourceTalkgroupAssignment("9100002", "NEDECN", 8801, Timeslot.TS1),
            SourceTalkgroupAssignment("9100006", "BrandMeister", 3123, Timeslot.TS2),
        )
        // BrandMeister's names come from its own feed; other networks keep RadioID's description.
        batch.talkgroups shouldContainExactly listOf(SourceTalkgroup("NEDECN", 8801, "New England Wide"))
    }

    @Test
    fun `countries and regions filter, by code or name`() {
        val canada = Context(recorded, mapOf("countries" to "CA"))
        plugin.fetch(canada).repeaters.single().let {
            it.nativeKey shouldBe "9100005"
            it.network shouldBe null
        }
        canada.warnings.single() shouldContain "is not a network name"
        plugin.fetch(Context(recorded, mapOf("countries" to "US", "regions" to "VT, Maine"))).repeaters.map { it.nativeKey } shouldContainExactly
            listOf("9100001", "9100006")
        plugin.fetch(Context(recorded)).repeaters.size shouldBe 4
    }

    @Test
    fun `offsets in RadioID's spellings`() {
        RadioidRepeatersPlugin.txHz(440_000_000, "+5.000") shouldBe 445_000_000
        RadioidRepeatersPlugin.txHz(440_000_000, "5.000") shouldBe 445_000_000
        RadioidRepeatersPlugin.txHz(146_940_000, "-0.600") shouldBe 146_340_000
        RadioidRepeatersPlugin.txHz(146_940_000, "-7.6") shouldBe 139_340_000
        RadioidRepeatersPlugin.txHz(146_940_000, "+600khz") shouldBe 147_540_000
        RadioidRepeatersPlugin.txHz(440_000_000, "449.987") shouldBe 449_987_000
        RadioidRepeatersPlugin.txHz(440_000_000, "-293.0") shouldBe null
        RadioidRepeatersPlugin.txHz(440_000_000, "") shouldBe null
        RadioidRepeatersPlugin.txHz(440_000_000, "simplex") shouldBe null
        RadioidRepeatersPlugin.txHz(146_940_000, "-.6") shouldBe 146_340_000
        RadioidRepeatersPlugin.txHz(146_940_000, "+.600") shouldBe 147_540_000
        RadioidRepeatersPlugin.txHz(146_940_000, ".0") shouldBe 146_940_000
        RadioidRepeatersPlugin.txHz(146_940_000, "-") shouldBe null
    }

    @Test
    fun `an answer that is not the list fails the run`() {
        shouldThrow<IllegalArgumentException> { plugin.fetch(Context("<html>".toByteArray())) }.message!! shouldContain "not JSON"
        shouldThrow<IllegalArgumentException> { plugin.fetch(Context("{}".toByteArray())) }.message!! shouldContain "no rptrs array"
    }

    @Test
    fun `it credits RadioID and keeps the United States by default`() {
        plugin.descriptor.terms!!.attributionUrl shouldBe "https://radioid.net/"
        plugin.descriptor.parameters.first { it.key == "countries" }.default shouldBe "United States"
    }
}
