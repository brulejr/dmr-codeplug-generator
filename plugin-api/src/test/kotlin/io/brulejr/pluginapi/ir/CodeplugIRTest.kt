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

package io.brulejr.pluginapi.ir

import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class CodeplugIRTest {

    private val settings = RadioSettings(callsign = "N0CALL", dmrId = 3123456)
    private val talkgroup = TalkgroupContact("tg-bm-3100", "USA", 3100)
    private val rxList = RxGroupList("rgl-1", "Local", listOf("tg-bm-3100"))
    private val digital = DigitalChannel(
        id = "ch-1-3100-ts1", name = "Rptr USA", rxHz = 446_500_000, txHz = 441_500_000, power = Power.HIGH,
        colorCode = 1, timeslot = Timeslot.TS1, txTalkgroupId = "tg-bm-3100", rxGroupListId = "rgl-1",
    )
    private val analog = AnalogChannel(
        id = "ch-1-fm", name = "Rptr FM", rxHz = 146_940_000, txHz = 146_340_000, power = Power.HIGH,
        bandwidth = Bandwidth.WIDE, txTone = Tone.Ctcss(1000),
    )

    private fun ir(
        channels: List<Channel> = listOf(digital, analog),
        zones: List<Zone> = listOf(Zone("zone-a", "A", listOf(digital.id, analog.id))),
        rxGroupLists: List<RxGroupList> = listOf(rxList),
        talkgroups: List<TalkgroupContact> = listOf(talkgroup),
    ) = CodeplugIR(settings, channels, zones, emptyList(), rxGroupLists, talkgroups)

    @Test
    fun `a consistent codeplug is accepted`() {
        ir()
    }

    @Test
    fun `duplicate ids are refused`() {
        shouldThrow<IllegalArgumentException> { ir(channels = listOf(digital, digital)) }.message shouldContain "duplicate channel ids"
    }

    @Test
    fun `references must point at existing elements`() {
        shouldThrow<IllegalArgumentException> { ir(zones = listOf(Zone("zone-a", "A", listOf("ch-missing")))) }
            .message shouldContain "zone 'zone-a' refers to unknown channels [ch-missing]"
        shouldThrow<IllegalArgumentException> { ir(talkgroups = emptyList()) }
            .message shouldContain "unknown talkgroup"
        shouldThrow<IllegalArgumentException> { ir(rxGroupLists = emptyList()) }
            .message shouldContain "unknown RX group list"
    }

    @Test
    fun `channels check their own values`() {
        shouldThrow<IllegalArgumentException> { digital.copy(colorCode = 16) }
        shouldThrow<IllegalArgumentException> { analog.copy(rxHz = 0) }
        shouldThrow<IllegalArgumentException> { RadioSettings("N0CALL", 0) }
        shouldThrow<IllegalArgumentException> { TalkgroupContact("tg", "Too big", 16_777_216) }
    }
}
