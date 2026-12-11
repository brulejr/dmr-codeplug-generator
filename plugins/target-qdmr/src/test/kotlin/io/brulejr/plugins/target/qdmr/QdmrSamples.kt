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

import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.ir.RxGroupList
import io.brulejr.pluginapi.ir.ScanList
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.CallType
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone

/** Made-up codeplugs for the golden tests: placeholder callsigns, ids and frequencies. */
object QdmrSamples {

    /** Digital and analog channels, talkgroups of every call type, RX group lists, zones and a scan list. */
    val MIXED = CodeplugIR(
        settings = RadioSettings(callsign = "N0CALL", dmrId = 1234567, introLines = listOf("N0CALL", "Test radio")),
        talkgroups = listOf(
            TalkgroupContact("tg-local", "Local", 9),
            TalkgroupContact("tg-ww", "Worldwide", 91),
            TalkgroupContact("tg-tac", "TAC 310", 310),
            TalkgroupContact("tg-parrot", "Parrot", 9990, CallType.PRIVATE),
            TalkgroupContact("tg-all", "All Call", 16777215, CallType.ALL),
        ),
        rxGroupLists = listOf(
            RxGroupList("rgl-local", "Local", listOf("tg-local", "tg-tac")),
            RxGroupList("rgl-wide", "Wide area", listOf("tg-ww")),
        ),
        channels = listOf(
            DigitalChannel(
                "r1-ts2-9", "Sample Local", 442_000_000, 447_000_000, Power.HIGH, colorCode = 1,
                timeslot = Timeslot.TS2, txTalkgroupId = "tg-local", rxGroupListId = "rgl-local",
            ),
            DigitalChannel(
                "r1-ts1-91", "Sample WW", 442_000_000, 447_000_000, Power.HIGH, colorCode = 1,
                timeslot = Timeslot.TS1, txTalkgroupId = "tg-ww", rxGroupListId = "rgl-wide",
            ),
            DigitalChannel(
                "r1-ts1-9990", "Sample Parrot", 442_000_000, 447_000_000, Power.MID, colorCode = 1,
                timeslot = Timeslot.TS1, txTalkgroupId = "tg-parrot",
            ),
            AnalogChannel(
                "r2", "Sample FM", 146_940_000, 146_340_000, Power.HIGH, Bandwidth.WIDE,
                rxTone = Tone.Ctcss(1000), txTone = Tone.Ctcss(1000), scanListId = "scan-fm",
            ),
            AnalogChannel(
                "r3", "Odd \"FM\" #2", 445_512_500, 440_512_500, Power.LOW, Bandwidth.NARROW,
                rxTone = Tone.Dcs(23, inverted = true), txTone = Tone.Dcs(23), scanListId = "scan-fm",
            ),
            AnalogChannel("s1", "2m Calling", 146_520_000, 146_520_000, Power.MIN, Bandwidth.WIDE, scanListId = "scan-fm"),
            DigitalChannel(
                "s2", "DMR Simplex", 441_000_000, 441_000_000, Power.MAX, colorCode = 15,
                timeslot = Timeslot.TS1, txTalkgroupId = "tg-all",
            ),
        ),
        zones = listOf(
            Zone("z-rep", "Repeaters", listOf("r1-ts2-9", "r1-ts1-91", "r1-ts1-9990", "r2", "r3")),
            Zone("z-simplex", "Simplex", listOf("s1", "s2")),
        ),
        scanLists = listOf(ScanList("scan-fm", "FM", listOf("r2", "r3", "s1"))),
    )

    /** One analog channel and nothing else: every empty section. */
    val MINIMAL = CodeplugIR(
        settings = RadioSettings(callsign = "N0CALL", dmrId = 1234567),
        channels = listOf(AnalogChannel("s1", "2m Calling", 146_520_000, 146_520_000, Power.HIGH, Bandwidth.WIDE)),
    )
}
