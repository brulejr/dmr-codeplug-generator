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
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.CallType
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import java.math.BigDecimal

/**
 * Writes a [CodeplugIR] as qdmr's extensible YAML by hand, in a fixed order, so the same IR
 * always gives the same bytes (ADR-0014, ADR-0023). Keys and enum names are those qdmr 0.15.1
 * reads and writes; anything left out takes qdmr's default.
 */
class QdmrYamlWriter(private val bootSection: Boolean = false) {

    /**
     * @param settings each channel's radio-only settings by channel id (ADR-0047); none keeps the fixed values
     * @param radio the target's radio-wide settings from the recipe page: mic gains and TX timer
     */
    fun write(
        ir: CodeplugIR,
        settings: (String) -> ParameterValues = { ParameterValues.EMPTY },
        radio: ParameterValues = ParameterValues.EMPTY,
    ): String {
        val channelIds = qdmrIds("ch", ir.channels.map { it.id })
        val contactIds = qdmrIds("cont", ir.talkgroups.map { it.id })
        val groupListIds = qdmrIds("grp", ir.rxGroupLists.map { it.id })
        val zoneIds = qdmrIds("zone", ir.zones.map { it.id })
        val scanListIds = qdmrIds("scan", ir.scanLists.map { it.id })
        val out = StringBuilder()

        out.line("---")
        out.line("version: $FORMAT_VERSION")
        out.line("settings:")
        val message1 = quote(ir.settings.introLines.getOrNull(0) ?: ir.settings.callsign)
        val message2 = quote(ir.settings.introLines.getOrNull(1) ?: "")
        if (bootSection) {
            // qdmr 0.15's own form; the RadioFoundry Codeplug Editor reads only this one (ADR-0031)
            out.line("  boot:")
            out.line("    message1: $message1")
            out.line("    message2: $message2")
        } else {
            out.line("  introLine1: $message1")
            out.line("  introLine2: $message2")
        }
        val micGain = radio.integer(MIC_GAIN)
        val fmMicGain = radio.integer(FM_MIC_GAIN)
        if (micGain == null && fmMicGain == null) {
            out.line("  micLevel: $DEFAULT_MIC_LEVEL")
        } else {
            // qdmr 0.15's own form, which alone has the FM mic gain apart from the digital one
            out.line("  audio:")
            out.line("    micGain: ${micGain ?: DEFAULT_MIC_LEVEL}")
            fmMicGain?.let { out.line("    fmMicGain: $it") }
        }
        out.line("  speech: false")
        out.line("  power: High")
        out.line("  squelch: 1")
        out.line("  vox: 0")
        radio.integer(TX_TIMER)?.let { out.line("  tot: $it s") }
        out.line("  defaultID: $RADIO_ID")
        out.line("radioIDs:")
        out.line("  - dmr: {id: $RADIO_ID, name: ${quote(ir.settings.callsign)}, number: ${ir.settings.dmrId}}")

        out.section("contacts", ir.talkgroups.isEmpty())
        ir.talkgroups.forEach { tg ->
            out.line(
                "  - dmr: {id: ${contactIds.getValue(tg.id)}, name: ${quote(tg.name)}, ring: false, " +
                    "type: ${callType(tg.callType)}, number: ${tg.number}}",
            )
        }

        out.section("groupLists", ir.rxGroupLists.isEmpty())
        ir.rxGroupLists.forEach { list ->
            out.line(
                "  - {id: ${groupListIds.getValue(list.id)}, name: ${quote(list.name)}, " +
                    "contacts: ${refs(list.talkgroupIds, contactIds)}}",
            )
        }

        out.section("channels", ir.channels.isEmpty())
        ir.channels.forEach { channel ->
            when (channel) {
                is DigitalChannel -> {
                    val values = settings(channel.id)
                    out.line("  - dmr:")
                    common(out, channel, values, channelIds, scanListIds)
                    out.line("      admit: ${admit(values.choice(TX_ADMIT), digital = true)}")
                    out.line("      colorCode: ${channel.colorCode}")
                    out.line("      timeSlot: ${timeSlot(channel.timeslot)}")
                    channel.rxGroupListId?.let { out.line("      groupList: ${groupListIds.getValue(it)}") }
                    channel.txTalkgroupId?.let { out.line("      contact: ${contactIds.getValue(it)}") }
                }
                is AnalogChannel -> {
                    val values = settings(channel.id)
                    out.line("  - fm:")
                    common(out, channel, values, channelIds, scanListIds)
                    values.integer(SQUELCH)?.let { out.line("      squelch: $it") }
                    out.line("      admit: ${admit(values.choice(TX_ADMIT), digital = false)}")
                    out.line("      rxTone: ${tone(channel.rxTone)}")
                    out.line("      txTone: ${tone(channel.txTone)}")
                    out.line("      bandwidth: ${bandwidth(channel.bandwidth)}")
                }
            }
        }

        out.section("zones", ir.zones.isEmpty())
        ir.zones.forEach { zone ->
            out.line("  - id: ${zoneIds.getValue(zone.id)}")
            out.line("    name: ${quote(zone.name)}")
            out.line("    A: ${refs(zone.channelIds, channelIds)}")
            out.line("    B: []")
        }

        out.section("scanLists", ir.scanLists.isEmpty())
        ir.scanLists.forEach { list ->
            out.line("  - id: ${scanListIds.getValue(list.id)}")
            out.line("    name: ${quote(list.name)}")
            out.line("    channels: ${refs(list.channelIds, channelIds)}")
        }
        out.line("...")
        return out.toString()
    }

    private fun common(out: StringBuilder, channel: Channel, values: ParameterValues, channelIds: Map<String, String>, scanListIds: Map<String, String>) {
        out.line("      id: ${channelIds.getValue(channel.id)}")
        out.line("      name: ${quote(channel.name)}")
        out.line("      rxFrequency: ${frequency(channel.rxHz)}")
        out.line("      txFrequency: ${frequency(channel.txHz)}")
        out.line("      rxOnly: ${values.bool(RX_ONLY)}")
        out.line("      power: ${values.choice(POWER)?.let(::powerLevel) ?: power(channel.power)}")
        channel.scanListId?.let { out.line("      scanListRef: ${scanListIds.getValue(it)}") }
    }

    private fun StringBuilder.line(text: String) {
        append(text).append('\n')
    }

    private fun StringBuilder.section(key: String, empty: Boolean) = line(if (empty) "$key: []" else "$key:")

    companion object {
        /** The qdmr release whose format this writes. */
        const val FORMAT_VERSION = "0.15.1"

        private const val RADIO_ID = "id1"
        private const val DEFAULT_MIC_LEVEL = 3L

        const val POWER = "power"
        const val RX_ONLY = "rxOnly"
        const val TX_ADMIT = "txAdmit"
        const val SQUELCH = "squelch"
        const val MIC_GAIN = "micGain"
        const val FM_MIC_GAIN = "fmMicGain"
        const val TX_TIMER = "txTimer"

        /** A `power` setting's value (`min` to `max`) as qdmr spells it. */
        fun powerLevel(value: String): String = value.replaceFirstChar { it.uppercase() }

        /**
         * A `txAdmit` setting's value as qdmr spells it (DMR: Always, Free, ColorCode; FM: Always, Free, Tone).
         * Unset, as before: ColorCode for DMR, Always for FM. Color code free on an FM channel is Free.
         */
        fun admit(value: String?, digital: Boolean): String = when (value) {
            "always" -> "Always"
            "channelFree" -> "Free"
            "colorCodeFree" -> if (digital) "ColorCode" else "Free"
            else -> if (digital) "ColorCode" else "Always"
        }

        /** qdmr's own ids, numbered in IR order: `ch1`, `cont1`, `grp1`, `zone1`, `scan1`. */
        fun qdmrIds(prefix: String, irIds: List<String>): Map<String, String> =
            irIds.mapIndexed { index, id -> id to "$prefix${index + 1}" }.toMap()

        private fun refs(ids: List<String>, qdmrIds: Map<String, String>): String =
            ids.joinToString(", ", "[", "]") { qdmrIds.getValue(it) }

        /** Megahertz with as many decimals as the frequency needs, at least one: `439.5625 MHz`, `146.0 MHz`. */
        fun frequency(hz: Long): String {
            val mhz = BigDecimal.valueOf(hz).movePointLeft(6).stripTrailingZeros()
            return (if (mhz.scale() < 1) mhz.setScale(1) else mhz).toPlainString() + " MHz"
        }

        /** No tone is `~`; CTCSS is `{ctcss: 67.0 Hz}`; DCS is `{dcs: n023}` or, inverted, `{dcs: i023}`. */
        fun tone(tone: Tone?): String = when (tone) {
            null -> "~"
            is Tone.Ctcss -> "{ctcss: ${BigDecimal.valueOf(tone.deciHz.toLong()).movePointLeft(1).toPlainString()} Hz}"
            is Tone.Dcs -> "{dcs: %s%03d}".format(if (tone.inverted) "i" else "n", tone.code)
        }

        fun power(power: Power): String = when (power) {
            Power.MIN -> "Min"
            Power.LOW -> "Low"
            Power.MID -> "Mid"
            Power.HIGH -> "High"
            Power.MAX -> "Max"
        }

        private fun timeSlot(timeslot: Timeslot): String = when (timeslot) {
            Timeslot.TS1 -> "TS1"
            Timeslot.TS2 -> "TS2"
        }

        private fun bandwidth(bandwidth: Bandwidth): String = when (bandwidth) {
            Bandwidth.NARROW -> "Narrow"
            Bandwidth.WIDE -> "Wide"
        }

        private fun callType(callType: CallType): String = when (callType) {
            CallType.GROUP -> "GroupCall"
            CallType.PRIVATE -> "PrivateCall"
            CallType.ALL -> "AllCall"
        }

        /** Every name in double quotes, so no name can read as a number, a flag or YAML syntax. */
        fun quote(text: String): String = buildString {
            append('"')
            text.forEach { c ->
                when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c < ' ' || c == '\u007f' -> append("\\x%02x".format(c.code))
                    else -> append(c)
                }
            }
            append('"')
        }
    }
}
