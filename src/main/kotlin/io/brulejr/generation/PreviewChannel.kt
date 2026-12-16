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

package io.brulejr.generation

import io.brulejr.catalog.formatMhz
import io.brulejr.catalog.toneLabel
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel

/**
 * One channel of the codeplug preview (ADR-0032), flat and with its references named, for the
 * recipe page and `GET /api/recipes/{id}/codeplug`.
 *
 * @property mode `DMR` or `FM`
 * @property talkgroup the DMR channel's transmit talkgroup, by name
 * @property rxGroupList the DMR channel's RX group list, by name
 * @property rxTone the FM channel's receive tone, `100.0` for CTCSS or `D023N` for DCS
 * @property scanList the channel's scan list, by name
 * @property settings a radio's view only: the channel's radio-only settings (ADR-0047) by label, as
 *   people read them; null where the view has none
 */
data class PreviewChannel(
    val id: String,
    val name: String,
    val mode: String,
    val rxHz: Long,
    val txHz: Long,
    val power: String,
    val colorCode: Int? = null,
    val timeslot: Int? = null,
    val talkgroup: String? = null,
    val rxGroupList: String? = null,
    val bandwidth: String? = null,
    val rxTone: String? = null,
    val txTone: String? = null,
    val scanList: String? = null,
    val settings: Map<String, String>? = null,
) {
    val rxMhz: String get() = formatMhz(rxHz)
    val txMhz: String get() = formatMhz(txHz)

    companion object {
        /** Every channel of [ir], in its order, with talkgroups, RX group lists and scan lists named. */
        fun of(ir: CodeplugIR): List<PreviewChannel> {
            val talkgroups = ir.talkgroups.associate { it.id to it.name }
            val groupLists = ir.rxGroupLists.associate { it.id to it.name }
            val scanLists = ir.scanLists.associate { it.id to it.name }
            return ir.channels.map { channel -> of(channel, talkgroups, groupLists, scanLists) }
        }

        /** Every channel of [ir], as [of] makes it, with its resolved radio-only [settings]. */
        fun of(ir: CodeplugIR, settings: ResolvedSettings): List<PreviewChannel> =
            of(ir).map { it.copy(settings = settings.texts(it.id)) }

        private fun of(
            channel: Channel,
            talkgroups: Map<String, String>,
            groupLists: Map<String, String>,
            scanLists: Map<String, String>,
        ): PreviewChannel = when (channel) {
            is DigitalChannel -> PreviewChannel(
                id = channel.id,
                name = channel.name,
                mode = "DMR",
                rxHz = channel.rxHz,
                txHz = channel.txHz,
                power = channel.power.name.lowercase(),
                colorCode = channel.colorCode,
                timeslot = channel.timeslot.ordinal + 1,
                talkgroup = channel.txTalkgroupId?.let(talkgroups::get),
                rxGroupList = channel.rxGroupListId?.let(groupLists::get),
                scanList = channel.scanListId?.let(scanLists::get),
            )
            is AnalogChannel -> PreviewChannel(
                id = channel.id,
                name = channel.name,
                mode = "FM",
                rxHz = channel.rxHz,
                txHz = channel.txHz,
                power = channel.power.name.lowercase(),
                bandwidth = channel.bandwidth.name.lowercase(),
                rxTone = toneLabel(channel.rxTone?.text),
                txTone = toneLabel(channel.txTone?.text),
                scanList = channel.scanListId?.let(scanLists::get),
            )
        }
    }
}
