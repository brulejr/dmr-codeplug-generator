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

package io.brulejr.plugins.source.qdmrimport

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
 * Imports a qdmr YAML codeplug, as qdmr or `dmrconf read` saves it (ADR-0041). Each upload is a
 * complete snapshot of the source (ADR-0012); its channels become repeaters, simplex channels
 * and talkgroup plans by [ChannelGrouping], as every codeplug import's do (ADR-0021).
 */
class QdmrImportSourcePlugin(private val datafill: QdmrImportDatafill) : SourcePlugin {

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.SOURCE,
        name = "qdmr codeplug",
        description = "Repeaters, simplex channels and talkgroup plans from a qdmr YAML codeplug, as qdmr or dmrconf saves it.",
        parameters = listOf(
            ParameterSpec(
                key = FILE,
                label = "Codeplug file",
                type = ParameterType.Upload(accept = listOf(".yaml", ".yml", "application/yaml", "text/yaml")),
                required = true,
                help = "The .yaml codeplug qdmr saves, or one dmrconf read from a radio",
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
        val upload = ctx.upload ?: throw IllegalArgumentException("a qdmr import needs an uploaded file")
        val bytes = upload.open().use { it.readNBytes(datafill.maxFileBytes + 1) }
        require(bytes.size <= datafill.maxFileBytes) { "the file is larger than ${datafill.maxFileBytes / 1024} KB" }
        val channels = QdmrYamlReader().read(decode(bytes).removePrefix("﻿"), ctx::warn)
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

    companion object {
        const val ID = "source-qdmr-import"
        const val FILE = "file"
        const val NETWORK = "network"
        const val SKIP_ZONES = "skipZones"
        const val DEFAULT_NETWORK = "BrandMeister"
    }
}
