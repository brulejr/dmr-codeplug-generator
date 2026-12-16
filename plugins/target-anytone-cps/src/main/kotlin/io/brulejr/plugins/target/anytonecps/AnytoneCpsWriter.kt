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

package io.brulejr.plugins.target.anytonecps

import io.brulejr.pluginapi.ir.AnalogChannel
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

/**
 * The codeplug files of the GD-168 CPS's CSV set (ADR-0033), as text by file name. Names must
 * already be the CPS's: plain, unique and short enough ([AnytoneCpsTargetPlugin] makes them so),
 * and the IR must have a talkgroup, as every channel names one.
 */
class AnytoneCpsWriter {

    /** @param settings each channel's radio-only settings by channel id (ADR-0047); none keeps the fixed values */
    fun write(ir: CodeplugIR, settings: (String) -> ParameterValues = { ParameterValues.EMPTY }): Map<String, String> {
        require(ir.talkgroups.isNotEmpty()) { "the CPS needs a talkgroup for every channel's Contact" }
        val talkgroups = ir.talkgroups.associateBy { it.id }
        val channelNames = ir.channels.associate { it.id to it.name }
        val scanLists = ir.scanLists.associate { it.id to it.name }
        val groupLists = ir.rxGroupLists.associate { it.id to it.name }
        val radioId = AnytoneText.clean(ir.settings.callsign, NAME_LENGTH)
        val fallback = ir.talkgroups.first()
        return linkedMapOf(
            CHANNELS to buildString {
                append(AnytoneText.row(CHANNEL_COLUMNS))
                ir.channels.forEachIndexed { index, channel ->
                    val row = when (channel) {
                        is DigitalChannel -> DIGITAL_DEFAULTS.toMutableList().apply {
                            val talkgroup = channel.txTalkgroupId?.let(talkgroups::get) ?: fallback
                            this[4] = "D-Digital"
                            this[6] = "12.5K"
                            this[9] = talkgroup.name
                            this[10] = callType(talkgroup.callType)
                            this[19] = channel.colorCode.toString()
                            this[20] = if (channel.timeslot == Timeslot.TS1) "1" else "2"
                            this[22] = channel.rxGroupListId?.let(groupLists::get) ?: NONE
                            this[60] = channel.colorCode.toString()
                        }
                        is AnalogChannel -> ANALOG_DEFAULTS.toMutableList().apply {
                            this[4] = "A-Analog"
                            this[6] = if (channel.bandwidth == Bandwidth.NARROW) "12.5K" else "25K"
                            this[7] = AnytoneText.tone(channel.rxTone)
                            this[8] = AnytoneText.tone(channel.txTone)
                            this[9] = fallback.name
                            this[10] = callType(fallback.callType)
                        }
                    }
                    row[0] = (index + 1).toString()
                    row[1] = channel.name
                    row[2] = AnytoneText.mhz(channel.rxHz)
                    row[3] = AnytoneText.mhz(channel.txHz)
                    val values = settings(channel.id)
                    row[5] = values.choice(POWER)?.let(::powerLevel) ?: power(channel.power)
                    values.choice(TX_ADMIT)?.let { row[12] = txPermit(it, channel is DigitalChannel) }
                    if (values.bool(RX_ONLY)) row[23] = "On"
                    row[11] = radioId
                    row[21] = channel.scanListId?.let(scanLists::get) ?: NONE
                    append(AnytoneText.row(row))
                }
            },
            RADIO_IDS to AnytoneText.row(listOf("No.", "Radio ID", "Name")) +
                AnytoneText.row(listOf("1", ir.settings.dmrId.toString(), radioId)),
            ZONES to buildString {
                append(AnytoneText.row(listOf("No.", "Zone Name", "Zone Channel Member", "A Channel", "B Channel")))
                ir.zones.forEachIndexed { index, zone ->
                    val members = zone.channelIds.mapNotNull(channelNames::get)
                    val first = members.firstOrNull().orEmpty()
                    append(AnytoneText.row(listOf((index + 1).toString(), zone.name, members.joinToString("|"), first, first)))
                }
            },
            SCAN_LISTS to buildString {
                append(AnytoneText.row(SCAN_COLUMNS))
                ir.scanLists.forEachIndexed { index, list ->
                    val members = list.channelIds.mapNotNull(channelNames::get).joinToString("|")
                    append(AnytoneText.row(listOf((index + 1).toString(), list.name, members) + SCAN_DEFAULTS))
                }
            },
            TALKGROUPS to buildString {
                append(AnytoneText.row(listOf("No.", "Radio ID", "Name", "Call Type", "Call Alert")))
                ir.talkgroups.forEachIndexed { index, tg ->
                    append(AnytoneText.row(listOf((index + 1).toString(), tg.number.toString(), tg.name, callType(tg.callType), "None")))
                }
            },
            RX_GROUP_LISTS to buildString {
                append(AnytoneText.row(listOf("No.", "Group Name", "Contact")))
                ir.rxGroupLists.forEachIndexed { index, list ->
                    val members = list.talkgroupIds.mapNotNull { talkgroups[it]?.name }.joinToString("|")
                    append(AnytoneText.row(listOf((index + 1).toString(), list.name, members)))
                }
            },
        )
    }

    companion object {
        const val CHANNELS = "Channel.CSV"
        const val RADIO_IDS = "RadioIDList.CSV"
        const val ZONES = "Zone.CSV"
        const val SCAN_LISTS = "ScanList.CSV"
        const val TALKGROUPS = "TalkGroups.CSV"
        const val RX_GROUP_LISTS = "ReceiveGroupCallList.CSV"
        const val NAME_LENGTH = 16
        private const val NONE = "None"

        const val POWER = "power"
        const val RX_ONLY = "rxOnly"
        const val TX_ADMIT = "txAdmit"

        /** The radio-only channel settings the CPS takes (ADR-0047); unset, each writes what it did before. */
        val CHANNEL_SETTINGS = listOf(
            ParameterSpec(
                POWER, "Power",
                ParameterType.Choice(
                    listOf(
                        ParameterOption("low", "Low"),
                        ParameterOption("middle", "Middle"),
                        ParameterOption("high", "High"),
                        ParameterOption("turbo", "Turbo"),
                    ),
                ),
                help = "The radio's own power level. Unset, the channel's power is mapped: minimum to low, maximum to turbo.",
            ),
            ParameterSpec(RX_ONLY, "RX only", ParameterType.Bool, default = "false", help = "PTT Prohibit: the radio only listens on the channel."),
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
                help = "Busy Lock/TX Permit: when the radio lets you transmit. Color code free is for DMR channels; FM channels take channel free.",
            ),
        )

        /** A `power` setting's value as the CPS spells it. */
        fun powerLevel(value: String): String = value.replaceFirstChar { it.uppercase() }

        /**
         * A `txAdmit` setting's value as the CPS spells its Busy Lock/TX Permit: always is "Always" for DMR and
         * "Off" for FM, as before. "Channel Free", "Same Color Code" and "Busy" are unconfirmed until a CPS import.
         */
        fun txPermit(value: String, digital: Boolean): String = when {
            value == "always" -> if (digital) "Always" else "Off"
            digital && value == "colorCodeFree" -> "Same Color Code"
            digital -> "Channel Free"
            else -> "Busy"
        }

        /** The CPS's power levels (owner, 2026-12-13): min and low are both Low. */
        fun power(power: Power): String = when (power) {
            Power.MIN, Power.LOW -> "Low"
            Power.MID -> "Middle"
            Power.HIGH -> "High"
            Power.MAX -> "Turbo"
        }

        fun callType(type: CallType): String = when (type) {
            CallType.GROUP -> "Group Call"
            CallType.PRIVATE -> "Private Call"
            CallType.ALL -> "All Call"
        }

        /** `Channel.CSV`'s 61 columns, as the CPS exports them (its spellings kept). */
        val CHANNEL_COLUMNS = listOf(
            "No.", "Channel Name", "Receive Frequency", "Transmit Frequency", "Channel Type", "Transmit Power", "Band Width",
            "CTCSS/DCS Decode", "CTCSS/DCS Encode", "Contact", "Contact Call Type", "Radio ID", "Busy Lock/TX Permit",
            "Squelch Mode", "Optional Signal", "DTMF ID", "2Tone ID", "5Tone ID", "PTT ID", "RX Color Code", "Slot", "Scan List",
            "Receive Group List", "PTT Prohibit", "Reverse", "Idle TX", "Slot Suit", "AES Digital Encryption",
            "Digital Encryption", "Call Confirmation", "Talk Around(Simplex)", "Work Alone", "Custom CTCSS", "2TONE Decode",
            "Ranging", "Through Mode", "APRS RX", "Analog APRS PTT Mode", "Digital APRS PTT Mode", "APRS Report Type",
            "Digital APRS Report Channel", "Correct Frequency[Hz]", "SMS Confirmation", "Exclude channel from roaming",
            "DMR MODE", "DataACK Disable", "R5ToneBot", "R5ToneEot", "Auto Scan", "Ana Aprs Mute", "Send Talker Aias",
            "AnaAprsTxPath", "ARC4", "ex_emg_kind", "idle_tx", "Compand", "DisturEn", "DisturFreq", "Rpga_Mdc",
            "dmr_crc_ignore", "TxCc",
        )

        /**
         * Every column's value for a channel made in the CPS, as the export shows it; the writer
         * fills the columns it owns over these (ADR-0033).
         */
        private val COMMON_DEFAULTS: List<String> = buildList {
            addAll(List(7) { "" }) // 0-6: number, name, frequencies, type, power, bandwidth
            addAll(listOf("Off", "Off")) // 7-8 CTCSS/DCS Decode and Encode
            addAll(List(3) { "" }) // 9-11: contact, call type, radio ID
            add("Off") // 12 Busy Lock/TX Permit
            add("Carrier") // 13 Squelch Mode
            add("Off") // 14 Optional Signal
            addAll(listOf("1", "1", "1")) // 15-17 DTMF, 2Tone, 5Tone ID
            add("Off") // 18 PTT ID
            add("1") // 19 RX Color Code
            add("1") // 20 Slot
            add("None") // 21 Scan List
            add("None") // 22 Receive Group List
            addAll(listOf("Off", "Off", "Off", "Off")) // 23-26 PTT Prohibit, Reverse, Idle TX, Slot Suit
            add("Normal Encryption") // 27 AES Digital Encryption
            addAll(listOf("Off", "Off", "Off", "Off")) // 28-31 Digital Encryption, Call Confirmation, Talk Around, Work Alone
            add("251.1") // 32 Custom CTCSS
            add("0") // 33 2TONE Decode
            addAll(List(6) { "Off" }) // 34-39 Ranging, Through Mode, APRS RX, APRS PTT modes, APRS Report Type
            add("1") // 40 Digital APRS Report Channel
            add("0") // 41 Correct Frequency[Hz]
            add("Off") // 42 SMS Confirmation
            add("0") // 43 Exclude channel from roaming
            add("1") // 44 DMR MODE
            addAll(List(15) { "0" }) // 45-59
            add("0") // 60 TxCc
        }

        private val DIGITAL_DEFAULTS = COMMON_DEFAULTS.toMutableList().apply { this[12] = "Always" }
        private val ANALOG_DEFAULTS = COMMON_DEFAULTS

        private val SCAN_COLUMNS = listOf(
            "No.", "Scan List Name", "Scan Channel Member", "Scan Mode", "Priority Channel Select", "Priority Channel 1",
            "Priority Channel 2", "Revert Channel", "Look Back Time A[s]", "Look Back Time B[s]", "Dropout Delay Time[s]", "Dwell Time[s]",
        )
        private val SCAN_DEFAULTS = listOf("Off", "Off", "Off", "Off", "Selected", "1.5", "2.5", "2.9", "2.9")

        init {
            check(COMMON_DEFAULTS.size == CHANNEL_COLUMNS.size) { "channel defaults and columns differ in number" }
        }
    }
}
