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
package io.brulejr.pluginapi.naming

import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.ChannelNameScope

/**
 * Finds channel names a format can't tell apart and reports each as an error, renaming nothing (ADR-0052,
 * decision 8): a target whose format links channels by name calls it from `prepare` with the names it would write.
 * An error refuses a generation (decision 9).
 */
object DuplicateChannelNames {
    const val CODE = "DUPLICATE_CHANNEL_NAME"

    /**
     * Reports, at the write stage, each name of [names] (by channel index of [ir]) repeated ignoring case within
     * [scope]: across the codeplug, or within each zone that holds the channels. [why] says why the format needs
     * them unique, such as "the CPS lists zone members by name, so each zone will hold the first of them".
     * Returns how many errors it reported.
     */
    fun report(ir: CodeplugIR, names: List<String>, scope: ChannelNameScope, why: String, report: ReportSink): Int {
        require(names.size == ir.channels.size) { "one name per channel" }
        val groups: List<Pair<String?, List<String>>> = when (scope) {
            ChannelNameScope.ANY -> emptyList()
            ChannelNameScope.CODEPLUG -> listOf(null to names)
            ChannelNameScope.ZONE -> {
                val index = ir.channels.withIndex().associate { (i, channel) -> channel.id to i }
                ir.zones.map { zone -> zone.name to zone.channelIds.mapNotNull { index[it] }.distinct().map { names[it] } }
            }
        }
        var errors = 0
        groups.forEach { (zone, members) ->
            members.groupBy { it.lowercase() }.values.filter { it.size > 1 }.forEach { same ->
                val where = zone?.let { " in zone \"$it\"" }.orEmpty()
                report.add(
                    ReportEntry(
                        Severity.ERROR, ReportStage.WRITE, CODE, same.first(),
                        "${same.size} channels named \"${same.first()}\"$where: $why. Turn on the zone suffix in the " +
                            "Channels transform, or rename them on this radio's Edits tab",
                    ),
                )
                errors++
            }
        }
        return errors
    }
}
