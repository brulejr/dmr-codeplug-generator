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

package io.brulejr.plugins.source.anytoneimport

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.codeplug.ChannelGrouping
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourcePlugin
import io.brulejr.pluginapi.source.StoragePolicy
import java.io.ByteArrayInputStream

/**
 * Imports a ZIP of an AnyTone CPS CSV export folder, such as the GD-168 CPS's (ADR-0041). Each
 * upload is a complete snapshot of the source (ADR-0012); its channels become repeaters,
 * simplex channels and talkgroup plans by [ChannelGrouping], as every codeplug import's do
 * (ADR-0021).
 */
class AnytoneImportSourcePlugin(private val datafill: AnytoneImportDatafill) : SourcePlugin {

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.SOURCE,
        name = "AnyTone CPS export",
        description = "Repeaters, simplex channels and talkgroup plans from a ZIP of an AnyTone CPS CSV export folder, such as the GD-168 CPS's.",
        parameters = listOf(
            ParameterSpec(
                key = FILE,
                label = "Export ZIP",
                type = ParameterType.Upload(accept = listOf(".zip", "application/zip", "application/x-zip-compressed")),
                required = true,
                help = "The CSV files the CPS exported, zipped: Channel.CSV, with Zone.CSV and TalkGroups.CSV; DigitalContactList.CSV is not needed",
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
        val upload = ctx.upload ?: throw IllegalArgumentException("an AnyTone import needs an uploaded ZIP")
        val bytes = upload.open().use { it.readNBytes(datafill.maxFileBytes + 1) }
        require(bytes.size <= datafill.maxFileBytes) { "the file is larger than ${datafill.maxFileBytes / 1024} KB" }
        val export = AnytoneExport.read(ByteArrayInputStream(bytes), AnytoneCsvReader.FILES, datafill.maxUnpackedBytes, ctx::warn)
        val channels = AnytoneCsvReader().read(export, ctx::warn)
        val skipZones = ctx.params.text(SKIP_ZONES)?.split(',').orEmpty()
        return ChannelGrouping(ctx.params.text(NETWORK) ?: DEFAULT_NETWORK, skipZones).group(channels, ctx::warn)
    }

    companion object {
        const val ID = "source-anytone-import"
        const val FILE = "file"
        const val NETWORK = "network"
        const val SKIP_ZONES = "skipZones"
        const val DEFAULT_NETWORK = "BrandMeister"
    }
}
