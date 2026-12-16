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

import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.target.DeviceFeature
import io.brulejr.pluginapi.target.DeviceProfile

/**
 * What a radio layer's edits may not do (ADR-0045, decision 5): go past the radio's [profile] in
 * its modes, counts or name lengths. The fit would cut such a breach back; a radio's edits are
 * refused instead, so what the owner types is what the radio gets.
 */
class RadioLimitCheck(private val profile: DeviceProfile) {

    private val limits = profile.limits
    private val radio = profile.name

    /**
     * The breaches of [ir], each with the editor field it shows on, what it concerns and why.
     * A codeplug the fit made has none; only edits make them.
     */
    fun breaches(ir: CodeplugIR): Set<Breach> {
        val found = linkedSetOf<Breach>()
        ir.channels.forEach { channel ->
            when {
                channel is AnalogChannel && DeviceFeature.ANALOG !in profile.features -> found += Breach("kind", channel.id, "is FM, and $radio has no FM channels")
                channel is DigitalChannel && DeviceFeature.DMR !in profile.features -> found += Breach("kind", channel.id, "is DMR, and $radio has no DMR channels")
                channel is DigitalChannel && channel.timeslot == Timeslot.TS2 && DeviceFeature.DUAL_TIMESLOT !in profile.features ->
                    found += Breach("timeslot", channel.id, "is 2, and $radio has timeslot 1 only")
            }
            limits.channelNameLength?.let { max ->
                if (channel.name.length > max) found += Breach("name", channel.id, "is longer than the $max characters $radio shows")
            }
        }
        limits.maxChannels?.let { max ->
            if (ir.channels.size > max) found += Breach("channels", "", "are more than the ${count(max)} $radio holds")
        }
        limits.maxTalkgroups?.let { max ->
            if (ir.talkgroups.size > max) found += Breach("talkgroup", "", "would make more talkgroups than the ${count(max)} $radio holds")
        }
        limits.maxZones?.let { max ->
            if (ir.zones.size > max) found += Breach("zones", "", "are more than the ${count(max)} $radio holds")
        }
        ir.zones.forEach { zone ->
            limits.maxChannelsPerZone?.let { max ->
                if (zone.channelIds.size > max) found += Breach("zone", zone.id, "\"${zone.name}\" would hold more than the ${count(max)} channels a zone of $radio holds")
            }
            limits.zoneNameLength?.let { max ->
                if (zone.name.length > max) found += Breach("zones.name", zone.id, "\"${zone.name}\" is longer than the $max characters $radio shows")
            }
        }
        limits.maxScanLists?.let { max ->
            if (ir.scanLists.size > max) found += Breach("scanList", "", "would make more scan lists than the ${count(max)} $radio holds")
        }
        ir.scanLists.forEach { list ->
            limits.maxChannelsPerScanList?.let { max ->
                if (list.channelIds.size > max) found += Breach("scanList", list.id, "\"${list.name}\" would hold more than the ${count(max)} channels a scan list of $radio holds")
            }
            limits.scanListNameLength?.let { max ->
                if (list.name.length > max) found += Breach("scanList", list.id, "\"${list.name}\" is longer than the $max characters $radio shows")
            }
        }
        return found
    }

    /** The breaches [after] has that [before] had not, by field: what a change brings, not what was there. */
    fun added(before: CodeplugIR, after: CodeplugIR): Map<String, String> {
        val old = breaches(before)
        return breaches(after).filterNot { it in old }.associate { it.field to it.message }
    }

    /**
     * @property field the editor field it shows on: a channel's cell, or `zone`, `zones`, `zones.name` and `channels`
     * @property subject the channel, zone or scan list id it concerns; empty for the whole codeplug
     */
    data class Breach(val field: String, val subject: String, val message: String)

    private fun count(n: Int) = "%,d".format(n)
}
