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

package io.brulejr.plugins.source.csvimport

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourcePlugin
import io.brulejr.pluginapi.source.StoragePolicy

/**
 * Imports repeaters and simplex channels from a CSV file in the documented format (PLAN.md
 * §6.4). Each upload is a complete snapshot of the source (ADR-0012).
 */
class CsvImportSourcePlugin(private val datafill: CsvImportDatafill) : SourcePlugin {

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.SOURCE,
        name = "CSV import",
        description = "Repeaters and simplex channels from your own CSV file. Each upload replaces the source's previous contents.",
        parameters = listOf(
            ParameterSpec(
                key = FILE,
                label = "CSV file",
                type = ParameterType.Upload(accept = listOf(".csv", "text/csv")),
                required = true,
                help = "UTF-8, comma separated, with a header row; see the column list",
            ),
        ),
    )

    override val storagePolicy = StoragePolicy.PERSIST

    override fun fetch(ctx: SourceContext): SourceBatch {
        val upload = ctx.upload ?: throw IllegalArgumentException("a CSV import needs an uploaded file")
        return upload.open().use { CsvImportReader(datafill.maxBadRowRatio).read(it, ctx::warn) }
    }

    companion object {
        const val ID = "source-csv-import"
        const val FILE = "file"
    }
}
