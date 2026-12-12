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

package io.brulejr.plugins.transform.core

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.StableIds
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.ScanList
import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.transform.TransformContext
import io.brulejr.pluginapi.transform.TransformPlugin

/**
 * Replaces the codeplug's scan lists (ADR-0029): with `perZone`, one list per zone holding the zone's channels,
 * named as the zone, and each channel scans the list of the first zone it is in; with `none`, no scan lists.
 * Run it after Zones. Lists longer than the radio holds are split by the fit.
 */
class ScanListsTransformPlugin : TransformPlugin {
    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.TRANSFORM,
        name = "Scan lists",
        description = "Gives each zone a scan list of its channels, or removes scan lists. Run it after Zones.",
        parameters = listOf(
            ParameterSpec(
                key = MODE,
                label = "Scan lists",
                type = ParameterType.Choice(listOf(ParameterOption(PER_ZONE, "One per zone"), ParameterOption(NONE, "None"))),
                default = PER_ZONE,
            ),
        ),
    )

    override fun apply(input: CodeplugIR, params: ParameterValues, ctx: TransformContext): CodeplugIR {
        if (params.choice(MODE) == NONE) return input.copy(scanLists = emptyList(), channels = input.channels.map { scanning(it, null) })
        val lists = input.zones.filter { it.channelIds.isNotEmpty() }.map { ScanList(StableIds.scanList(it.name), it.name, it.channelIds) }
            .distinctBy { it.id }
        val listOf = HashMap<String, String>()
        lists.forEach { list -> list.channelIds.forEach { listOf.putIfAbsent(it, list.id) } }
        return input.copy(scanLists = lists, channels = input.channels.map { scanning(it, listOf[it.id]) })
    }

    private fun scanning(channel: Channel, scanListId: String?): Channel = when (channel) {
        is DigitalChannel -> channel.copy(scanListId = scanListId)
        is AnalogChannel -> channel.copy(scanListId = scanListId)
    }

    companion object {
        const val ID = "transform-scan-lists"
        const val MODE = "mode"
        const val PER_ZONE = "perZone"
        const val NONE = "none"
    }
}
