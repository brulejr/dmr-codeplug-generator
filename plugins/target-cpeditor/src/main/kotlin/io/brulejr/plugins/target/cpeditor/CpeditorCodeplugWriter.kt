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

package io.brulejr.plugins.target.cpeditor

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
import io.brulejr.pluginapi.radio.Timeslot
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode

/**
 * Puts a codeplug into a base CPEditor `.json` (ADR-0034): its `Contacts`, `RX groups`, `Scan lists` and `Zones` are
 * replaced, and `Basic parameters` gets the radio's name and DMR ID. Every other field of the base is left as it is.
 * The codeplug's names must already be the radio's, and every channel must be in a zone.
 */
class CpeditorCodeplugWriter {

    private val nodes = JsonNodeFactory.instance

    /** A private contact for the radio's contact list, under its unique [name]. */
    data class Contact(val name: String, val dmrId: Int)

    /** @param settings each channel's radio-only settings by channel id (ADR-0047); none keeps the fixed values */
    fun fill(root: ObjectNode, ir: CodeplugIR, privates: List<Contact>, settings: (String) -> ParameterValues = { ParameterValues.EMPTY }) {
        val talkgroups = ir.talkgroups.associateBy { it.id }
        val groupLists = ir.rxGroupLists.associateBy { it.id }
        val scanLists = ir.scanLists.associateBy { it.id }
        val channels = ir.channels.associateBy { it.id }
        val zoneOf = mutableMapOf<String, String>()
        ir.zones.forEach { zone -> zone.channelIds.forEach { zoneOf.putIfAbsent(it, zone.name) } }

        root.set(
            CONTACTS,
            nodes.arrayNode().apply {
                ir.talkgroups.forEach { tg -> add(contact(size() + 1, tg.name, tg.number, callType(tg.callType))) }
                privates.forEach { c -> add(contact(size() + 1, c.name, c.dmrId, "Private")) }
            },
        )
        root.set(
            RX_GROUPS,
            nodes.arrayNode().apply {
                ir.rxGroupLists.forEach { list ->
                    add(
                        nodes.objectNode().put("Name", list.name).set(
                            "Contacts",
                            nodes.arrayNode().apply { list.talkgroupIds.forEach { add(talkgroups.getValue(it).name) } },
                        ),
                    )
                }
            },
        )
        root.set(
            SCAN_LISTS,
            nodes.arrayNode().apply {
                ir.scanLists.forEach { list ->
                    add(
                        nodes.objectNode()
                            .put("Name", list.name)
                            .put("Talkback", "On")
                            .put("Scan TX Mode", "Current Channel")
                            .put("Appointed channel group ID", 0)
                            .put("Appointed channel channel ID", 0)
                            .set(
                                "Selected channels",
                                nodes.arrayNode().apply {
                                    list.channelIds.forEach { id ->
                                        add(nodes.objectNode().put("Group", zoneOf.getValue(id)).put("Channel", channels.getValue(id).name))
                                    }
                                },
                            ),
                    )
                }
            },
        )
        root.set(
            ZONES,
            nodes.arrayNode().apply {
                ir.zones.forEachIndexed { z, zone ->
                    add(
                        nodes.objectNode().put("ID", z + 1).put("Name", zone.name).set(
                            "Channels",
                            nodes.arrayNode().apply {
                                zone.channelIds.forEachIndexed { c, id ->
                                    val channel = channels.getValue(id)
                                    add(
                                        channel(
                                            c + 1, channel, settings(id),
                                            channel.scanListId?.let { scanLists.getValue(it).name },
                                            (channel as? DigitalChannel)?.rxGroupListId?.let { groupLists.getValue(it).name },
                                            (channel as? DigitalChannel)?.txTalkgroupId?.let { talkgroups.getValue(it).name },
                                        ),
                                    )
                                }
                            },
                        ),
                    )
                }
            },
        )
        (root.get(BASIC) as? ObjectNode)?.let { basic ->
            basic.put("Radio name", CpeditorText.clean(ir.settings.callsign, RADIO_NAME_LENGTH))
            basic.put("DMR ID", ir.settings.dmrId)
        }
    }

    private fun contact(id: Int, name: String, number: Int, type: String): ObjectNode =
        nodes.objectNode().put("ID", id).put("Name", name).put("DMR ID", number).put("Type", type)

    private fun callType(type: CallType): String = when (type) {
        CallType.GROUP -> "Group"
        CallType.PRIVATE -> "Private"
        CallType.ALL -> "All"
    }

    /** One channel, its fields in CPEditor's order; settings the codeplug does not carry take the DB25-D's defaults. */
    private fun channel(id: Int, channel: Channel, values: ParameterValues, scanList: String?, rxGroup: String?, contact: String?): ObjectNode {
        val digital = channel as? DigitalChannel
        val analog = channel as? AnalogChannel
        val slot = if (digital?.timeslot == Timeslot.TS2) "TS2" else "TS1"
        val colorCode = digital?.colorCode ?: 1
        return nodes.objectNode()
            .put("ID", id)
            .put("Type", if (digital != null) "DIGITAL" else "ANALOG")
            .put("Name", channel.name)
            .put("Rx Freq", channel.rxHz)
            .put("Tx Freq", channel.txHz)
            .put("Tx Power", values.choice(POWER)?.uppercase() ?: CpeditorText.power(channel.power))
            .put("Rx only", if (values.bool(RX_ONLY)) ON else OFF)
            .put("Alarm", OFF)
            .put("Prompt", OFF)
            .put("PCT", "PATCS")
            .put("DMR Mode", if (channel.rxHz == channel.txHz) "Simplex" else "Double Slot")
            .put("TS Rx", slot)
            .put("TS Tx", slot)
            .put("RX CC", colorCode)
            .put("TX CC", colorCode)
            .put("MSG Type", "UNCONFIRMED")
            .put("TX Policy", "IMPOLITE")
            .put("RXGroup Name", rxGroup ?: OFF)
            .put("Scan List Name", scanList ?: OFF)
            .put("Contact Name", contact ?: OFF)
            .put("EAS", OFF)
            .put("Bandwidth", if (analog?.bandwidth == Bandwidth.WIDE) "25KHz" else "12.5KHz")
            .put("Tone Type Tx", CpeditorText.toneType(analog?.txTone))
            .put("Tone Tx", CpeditorText.toneValue(analog?.txTone))
            .put("Tone Type Rx", CpeditorText.toneType(analog?.rxTone))
            .put("Tone Rx", CpeditorText.toneValue(analog?.rxTone))
            .put("APRS Channel", 0)
            .put("Relay Monitor", OFF)
            .put("Relay Mode", OFF)
            .put("Encryption", 0)
    }

    companion object {
        const val POWER = "power"
        const val RX_ONLY = "rxOnly"

        /**
         * The radio-only channel settings written (ADR-0047). TX Policy waits for its other values: only
         * IMPOLITE is seen in a CPEditor file.
         */
        val CHANNEL_SETTINGS = listOf(
            ParameterSpec(
                POWER, "Power", ParameterType.Choice(listOf(ParameterOption("low", "Low"), ParameterOption("high", "High"))),
                help = "The radio's own power level. Unset, the channel's power is mapped: medium and above to high.",
            ),
            ParameterSpec(RX_ONLY, "RX only", ParameterType.Bool, default = "false", help = "Rx only: the radio only listens on the channel."),
        )

        const val CONTACTS = "Contacts"
        const val RX_GROUPS = "RX groups"
        const val SCAN_LISTS = "Scan lists"
        const val ZONES = "Zones"
        const val BASIC = "Basic parameters"
        const val NAME_LENGTH = 10
        const val RADIO_NAME_LENGTH = 16
        private const val OFF = "OFF"
        private const val ON = "ON"
    }
}
