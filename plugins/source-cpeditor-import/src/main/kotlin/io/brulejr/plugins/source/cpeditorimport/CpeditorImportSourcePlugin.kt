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

package io.brulejr.plugins.source.cpeditorimport

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.codeplug.ChannelGrouping
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourcePlugin
import io.brulejr.pluginapi.source.StoragePolicy
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Imports a codeplug as CPEditor saves it for Radioddity radios: the JSON codeplug or the CSV
 * channel export, told apart by their content. Each upload is a complete snapshot of the
 * source (ADR-0012); how channels become repeaters is in [ChannelGrouping] (ADR-0021).
 */
class CpeditorImportSourcePlugin(private val datafill: CpeditorImportDatafill) : SourcePlugin {

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.SOURCE,
        name = "CPEditor codeplug",
        description = "Repeaters, simplex channels and talkgroup plans from a codeplug CPEditor saved for a Radioddity radio: " +
            "its JSON file or its CSV channel export.",
        parameters = listOf(
            ParameterSpec(
                key = FILE,
                label = "Codeplug file",
                type = ParameterType.Upload(accept = listOf(".json", ".csv", "application/json", "text/csv")),
                required = true,
                help = "The .json codeplug or the .csv channel export",
            ),
            ParameterSpec(
                key = NETWORK,
                label = "Talkgroup network",
                type = ParameterType.Text(maxLength = 40),
                default = DEFAULT_NETWORK,
                help = "The DMR network the codeplug's talkgroups belong to",
            ),
            ParameterSpec(
                key = SKIP_ZONES,
                label = "Zones to skip",
                type = ParameterType.Text(maxLength = 500),
                help = "Zone names, separated by commas, whose channels are left out, such as a test zone",
            ),
        ),
    )

    override val storagePolicy = StoragePolicy.PERSIST

    override fun fetch(ctx: SourceContext): SourceBatch {
        val upload = ctx.upload ?: throw IllegalArgumentException("a CPEditor import needs an uploaded file")
        val bytes = upload.open().use { it.readNBytes(datafill.maxFileBytes + 1) }
        require(bytes.size <= datafill.maxFileBytes) { "the file is larger than ${datafill.maxFileBytes / 1024} KB" }
        val text = decode(bytes).removePrefix("﻿")
        val channels = when (formatOf(text)) {
            Format.JSON -> CpeditorJsonReader().read(text, ctx::warn)
            Format.CSV -> CpeditorCsvReader().read(text, ctx::warn)
        }
        val skipZones = ctx.params.text(SKIP_ZONES)?.split(',').orEmpty()
        return ChannelGrouping(ctx.params.text(NETWORK) ?: DEFAULT_NETWORK, skipZones).group(channels, ctx::warn)
    }

    private fun decode(bytes: ByteArray): String = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        throw IllegalArgumentException("the file is not UTF-8 text")
    }

    enum class Format { JSON, CSV }

    companion object {
        const val ID = "source-cpeditor-import"
        const val FILE = "file"
        const val NETWORK = "network"
        const val SKIP_ZONES = "skipZones"
        const val DEFAULT_NETWORK = "BrandMeister"

        /** A JSON codeplug starts with `{`; anything else is read as the CSV export. */
        fun formatOf(text: String): Format = if (text.trimStart().startsWith("{")) Format.JSON else Format.CSV
    }
}
