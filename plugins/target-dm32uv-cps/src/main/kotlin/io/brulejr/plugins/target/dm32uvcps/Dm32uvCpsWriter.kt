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

package io.brulejr.plugins.target.dm32uvcps

import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.CallType
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import java.math.BigDecimal

/**
 * Writes a codeplug as the DM-32UV CPS's own CSV import files, in the column layout and
 * spelling of the CPS's export (factory export of 2026-12-05). The CPS links records by name,
 * so [ir] must already have unique, clean names (see [Dm32uvCpsTargetPlugin]). Fields the
 * codeplug does not carry keep the factory channels' values.
 */
class Dm32uvCpsWriter {

    /**
     * The CSV files by file name, in the order the README says to import them; each channel's
     * radio-only [settings] (ADR-0047) by channel id, none giving the fixed values.
     */
    fun write(ir: CodeplugIR, settings: (String) -> ParameterValues = { ParameterValues.EMPTY }): Map<String, String> {
        val channelNames = ir.channels.associate { it.id to it.name }
        val talkgroupNames = ir.talkgroups.associate { it.id to it.name }
        val groupListNames = ir.rxGroupLists.associate { it.id to it.name }
        val scanListNames = ir.scanLists.associate { it.id to it.name }
        val radioName = radioName(ir)
        return linkedMapOf(
            DMR_IDS to csv(
                "No.,Radio ID,Radio Name",
                listOf(listOf("1", ir.settings.dmrId.toString(), radioName)),
            ),
            TALKGROUPS to csv(
                "No.,Name,ID,Type",
                ir.talkgroups.mapIndexed { i, tg -> listOf("${i + 1}", tg.name, tg.number.toString(), callType(tg.callType)) },
            ),
            RX_GROUP_LISTS to csv(
                "No.,RX Group Name,Contact Members",
                ir.rxGroupLists.mapIndexed { i, list ->
                    listOf("${i + 1}", list.name, list.talkgroupIds.joinToString("") { talkgroupNames.getValue(it) + "|" })
                },
            ),
            CHANNELS to csv(
                CHANNEL_HEADER,
                ir.channels.mapIndexed { i, channel ->
                    channelRow(i + 1, channel, settings(channel.id), radioName, scanListNames, talkgroupNames, groupListNames)
                },
            ),
            ZONES to csv(
                "No.,Zone Name,Channel Members",
                ir.zones.mapIndexed { i, zone ->
                    listOf("${i + 1}", zone.name, zone.channelIds.joinToString("|") { channelNames.getValue(it) })
                },
            ),
            SCAN_LISTS to csv(
                "No.,Scan Name,CTC Scan Mode,Scan Tx Mode,Hang Time,Priority Channel 1,Priority Channel 2," +
                    "Designed Channel,Priority Sweep Time,Talkback,Channel Members",
                ir.scanLists.mapIndexed { i, list ->
                    val members = list.channelIds.map { channelNames.getValue(it) }
                    listOf(
                        "${i + 1}", list.name, "Detection CTC", "Current Channel", "3.0", NONE, NONE,
                        members.firstOrNull() ?: NONE, "500", "0", members.joinToString("") { "$it|" },
                    )
                },
            ),
        )
    }

    private fun channelRow(
        number: Int,
        channel: Channel,
        settings: ParameterValues,
        radioName: String,
        scanLists: Map<String, String>,
        talkgroups: Map<String, String>,
        groupLists: Map<String, String>,
    ): List<String> {
        val digital = channel as? DigitalChannel
        val analog = channel as? AnalogChannel
        return listOf(
            number.toString(),
            channel.name,
            if (digital != null) "Digital" else "Analog",
            CpsText.mhz(channel.rxHz),
            CpsText.mhz(channel.txHz),
            settings.choice(POWER)?.let(::powerLevel) ?: power(channel.power),
            if (analog?.bandwidth == Bandwidth.WIDE) "25KHz" else "12.5KHz",
            channel.scanListId?.let(scanLists::getValue) ?: NONE,
            txAdmit(settings.choice(TX_ADMIT), digital != null),
            NONE, // Emergency System
            (settings.integer(SQUELCH) ?: DEFAULT_SQUELCH).toString(),
            "Off", // APRS Report Type
            if (settings.bool(RX_ONLY)) "1" else "0", // Forbid TX
            "0", // APRS Receive
            if (settings.has(TALKAROUND) && !settings.bool(TALKAROUND)) "1" else "0", // Forbid Talkaround
            "0", "0", "0", "0", "0", "0", // Auto Scan ... Digital APRS PTT Mode
            digital?.txTalkgroupId?.let(talkgroups::getValue) ?: NONE,
            digital?.rxGroupListId?.let(groupLists::getValue) ?: NONE,
            (digital?.colorCode ?: 1).toString(),
            if (digital?.timeslot == Timeslot.TS2) "Slot 2" else "Slot 1",
            "0", // Encryption
            NONE, // Encryption ID
            "1", // APRS Report Channel
            "0", "0", "0", // Direct Dual Mode, Private Confirm, Short Data Confirm
            radioName,
            tone(analog?.rxTone),
            tone(analog?.txTone),
            NONE, // Scramble
            "Carrier/CTC", // RX Squelch Mode
            NONE, // Signaling Type
            "OFF", // PTT ID
            "0", "0", // VOX Function, PTT ID Display
        )
    }

    private fun csv(header: String, rows: List<List<String>>): String = buildString {
        append(header).append('\n')
        rows.forEach { append(it.joinToString(",")).append('\n') }
    }

    companion object {
        const val DMR_IDS = "dmrids.csv"
        const val TALKGROUPS = "talkgroups.csv"
        const val RX_GROUP_LISTS = "rxgrouplist.csv"
        const val CHANNELS = "channels.csv"
        const val ZONES = "zones.csv"
        const val SCAN_LISTS = "scanlist.csv"
        private const val NONE = "None"

        /** The columns of the CPS's channel export, in order. */
        const val CHANNEL_HEADER =
            "No.,Channel Name,Channel Type,RX Frequency[MHz],TX Frequency[MHz],Power,Band Width,Scan List,TX Admit," +
                "Emergency System,Squelch Level,APRS Report Type,Forbid TX,APRS Receive,Forbid Talkaround,Auto Scan," +
                "Lone Work,Emergency Indicator,Emergency ACK,Analog APRS PTT Mode,Digital APRS PTT Mode,TX Contact," +
                "RX Group List,Color Code,Time Slot,Encryption,Encryption ID,APRS Report Channel,Direct Dual Mode," +
                "Private Confirm,Short Data Confirm,DMR ID,CTC/DCS Decode,CTC/DCS Encode,Scramble,RX Squelch Mode," +
                "Signaling Type,PTT ID,VOX Function,PTT ID Display"

        /** The name of the codeplug's one DMR ID entry, which every channel transmits with. */
        fun radioName(ir: CodeplugIR): String = CpsText.clean(ir.settings.callsign, NAME_LENGTH)

        const val POWER = "power"
        const val RX_ONLY = "rxOnly"
        const val TX_ADMIT = "txAdmit"
        const val SQUELCH = "squelch"
        const val TALKAROUND = "talkaround"
        const val DEFAULT_SQUELCH = 3L

        /** The radio-only channel settings the CPS takes (ADR-0047); each default is what is written without one. */
        val CHANNEL_SETTINGS = listOf(
            ParameterSpec(
                POWER, "Power",
                ParameterType.Choice(listOf(ParameterOption("low", "Low"), ParameterOption("middle", "Middle"), ParameterOption("high", "High"))),
                help = "The radio's own power level. Unset, the channel's power is mapped: minimum to low, maximum to high.",
            ),
            ParameterSpec(RX_ONLY, "RX only", ParameterType.Bool, default = "false", help = "Forbid TX: the radio only listens on the channel."),
            ParameterSpec(
                TX_ADMIT, "TX admit",
                ParameterType.Choice(
                    listOf(
                        ParameterOption("always", "Always"),
                        ParameterOption("channelFree", "Channel free"),
                        ParameterOption("colorCodeFree", "Color code free"),
                    ),
                ),
                default = "always",
                help = "When the radio lets you transmit. Color code free is for DMR channels; FM channels take channel free.",
            ),
            ParameterSpec(SQUELCH, "Squelch level", ParameterType.Integer(0, 9), default = DEFAULT_SQUELCH.toString()),
            ParameterSpec(
                TALKAROUND, "Talk around", ParameterType.Bool, default = "true",
                help = "Whether the radio's talk around works on the channel: off writes Forbid Talkaround.",
            ),
        )

        /** A `power` setting's value as the CPS spells it. */
        fun powerLevel(value: String): String = value.replaceFirstChar { it.uppercase() }

        /** A `txAdmit` setting's value as the CPS spells it; unset, always: "Always" for DMR, "Allow TX" for FM. */
        fun txAdmit(value: String?, digital: Boolean): String = when (value) {
            "channelFree" -> "Channel Free"
            "colorCodeFree" -> if (digital) "Color Code Free" else "Channel Free"
            else -> if (digital) "Always" else "Allow TX"
        }

        /** The CPS's three power levels: minimum and maximum fall to the nearest. */
        fun power(power: Power): String = when (power) {
            Power.MIN, Power.LOW -> "Low"
            Power.MID -> "Middle"
            Power.HIGH, Power.MAX -> "High"
        }

        /**
         * A tone as `100.0` (CTCSS) or `D023N` / `D023I` (DCS, normal or inverted). Not yet seen
         * in a real CPS export: the owner's factory export has no tones (ADR-0030, step 5c).
         */
        fun tone(tone: Tone?): String = when (tone) {
            null -> NONE
            is Tone.Ctcss -> BigDecimal.valueOf(tone.deciHz.toLong()).movePointLeft(1).toPlainString()
            is Tone.Dcs -> tone.text
        }

        fun callType(callType: CallType): String = when (callType) {
            CallType.GROUP -> "Group Call"
            CallType.PRIVATE -> "Private Call"
            CallType.ALL -> "All Call"
        }

        const val NAME_LENGTH = 16
    }
}
