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
import io.brulejr.pluginapi.candidate.CandidateRepeater
import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.naming.NameFit
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.transform.TransformContext
import io.brulejr.pluginapi.transform.TransformPlugin

/**
 * Names repeater channels from templates (ADR-0029): DMR channels from [TEMPLATE], FM channels from
 * [FM_TEMPLATE], then [ABBREVIATIONS], then shortened to the radio's channel-name length. Simplex channels
 * keep their names. A template that comes out empty leaves the channel's name as it was.
 */
class NamesTransformPlugin : TransformPlugin {
    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.TRANSFORM,
        name = "Names",
        description = "Names repeater channels from a template, abbreviates words, and fits names to the radio.",
        parameters = listOf(
            ParameterSpec(
                key = TEMPLATE,
                label = "DMR channel name",
                type = ParameterType.Text(maxLength = 100, pattern = NameTemplate.PATTERN),
                default = "{tg}",
                help = PLACEHOLDER_HELP,
            ),
            ParameterSpec(
                key = FM_TEMPLATE,
                label = "FM channel name",
                type = ParameterType.Text(maxLength = 100, pattern = NameTemplate.PATTERN),
                default = "{name}",
                help = "Placeholders as above; {tg}, {tgnum} and {ts} are empty for FM",
            ),
            ParameterSpec(
                key = ABBREVIATIONS,
                label = "Abbreviations",
                type = ParameterType.Text(maxLength = 1000, pattern = Abbreviations.PATTERN),
                help = "Whole words to shorten, as word=short separated by commas, such as Wide=Wd, Local=Lcl",
            ),
        ),
    )

    override fun apply(input: CodeplugIR, params: ParameterValues, ctx: TransformContext): CodeplugIR {
        val digital = NameTemplate(params.text(TEMPLATE) ?: "{tg}")
        val analog = NameTemplate(params.text(FM_TEMPLATE) ?: "{name}")
        val abbreviations = Abbreviations(params.text(ABBREVIATIONS))
        val max = ctx.deviceProfile.limits.channelNameLength
        val talkgroups = input.talkgroups.associateBy { it.id }
        val channels = input.channels.map { channel ->
            val repeater = channel.provenance?.candidateId?.let(ctx::candidate) as? CandidateRepeater
                ?: return@map channel
            val values = buildMap {
                put("name", repeater.name)
                put("city", repeater.city.orEmpty())
                put("callsign", repeater.callsign.orEmpty())
                put("band", band(channel.rxHz))
                if (channel is DigitalChannel) {
                    val talkgroup = channel.txTalkgroupId?.let(talkgroups::get)
                    put("mode", "DMR")
                    put("tg", talkgroup?.name.orEmpty())
                    put("tgnum", talkgroup?.number?.toString().orEmpty())
                    put("ts", channel.timeslot.name)
                } else {
                    put("mode", "FM")
                }
            }
            val template = if (channel is DigitalChannel) digital else analog
            val full = abbreviations.apply(template.render(values)).ifEmpty { return@map channel }
            val fitted = NameFit.shorten(full, max)
            if (fitted != full) {
                ctx.report.add(
                    ReportEntry(
                        Severity.INFO,
                        ReportStage.transform(ID),
                        "NAME_SHORTENED",
                        full,
                        "named \"$fitted\", as ${ctx.deviceProfile.name} shows $max characters",
                    ),
                )
            }
            renamed(channel, fitted)
        }
        return input.copy(channels = channels)
    }

    private fun renamed(channel: Channel, name: String): Channel = when (channel) {
        is DigitalChannel -> channel.copy(name = name)
        is AnalogChannel -> channel.copy(name = name)
    }

    /** The amateur band a receive frequency falls in, as hams name it. */
    private fun band(rxHz: Long): String = when (rxHz) {
        in 50_000_000L..54_000_000L -> "6m"
        in 136_000_000L..174_000_000L -> "VHF"
        in 219_000_000L..225_000_000L -> "1.25m"
        in 400_000_000L..520_000_000L -> "UHF"
        in 902_000_000L..928_000_000L -> "33cm"
        else -> ""
    }

    companion object {
        const val ID = "transform-names"
        const val TEMPLATE = "template"
        const val FM_TEMPLATE = "fmTemplate"
        const val ABBREVIATIONS = "abbreviations"

        private val PLACEHOLDER_HELP =
            "Placeholders: " + NameTemplate.PLACEHOLDERS.joinToString(" ") { "{$it}" } +
                ". {tg} is the talkgroup's name, {ts} TS1 or TS2, {band} VHF or UHF"
    }
}
