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

package io.brulejr.plugins.source.chirpimport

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
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Imports a CHIRP CSV export, analog only (ADR-0041). Each upload is a complete snapshot of
 * the source (ADR-0012); its channels become FM repeaters and simplex channels by
 * [ChannelGrouping], as every codeplug import's do (ADR-0021). CHIRP has no zones, so there
 * are no places, and repeaters are named from their channels.
 */
class ChirpImportSourcePlugin(private val datafill: ChirpImportDatafill) : SourcePlugin {

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.SOURCE,
        name = "CHIRP export",
        description = "FM repeaters and simplex channels with their tones from a CHIRP CSV export.",
        parameters = listOf(
            ParameterSpec(
                key = FILE,
                label = "CHIRP CSV file",
                type = ParameterType.Upload(accept = listOf(".csv", "text/csv")),
                required = true,
                help = "The .csv CHIRP saves with File, Export; FM and NFM channels are read",
            ),
        ),
    )

    override val storagePolicy = StoragePolicy.PERSIST

    override fun fetch(ctx: SourceContext): SourceBatch {
        val upload = ctx.upload ?: throw IllegalArgumentException("a CHIRP import needs an uploaded file")
        val bytes = upload.open().use { it.readNBytes(datafill.maxFileBytes + 1) }
        require(bytes.size <= datafill.maxFileBytes) { "the file is larger than ${datafill.maxFileBytes / 1024} KB" }
        val channels = ChirpCsvReader().read(decode(bytes).removePrefix("﻿"), ctx::warn)
        // No DMR in a CHIRP file, so the network is never used; no zones, so nothing to skip.
        return ChannelGrouping(NO_NETWORK, emptyList()).group(channels, ctx::warn)
    }

    /** UTF-8 when it is valid UTF-8, and otherwise Windows-1252. */
    private fun decode(bytes: ByteArray): String = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        String(bytes, Charset.forName("windows-1252"))
    }

    companion object {
        const val ID = "source-chirp-import"
        const val FILE = "file"
        private const val NO_NETWORK = ""
    }
}
