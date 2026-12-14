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

import org.springframework.boot.actuate.info.Info
import org.springframework.boot.actuate.info.InfoContributor

class AnytoneImportInfoContributor(
    private val plugin: AnytoneImportSourcePlugin,
    private val datafill: AnytoneImportDatafill,
) : InfoContributor {

    override fun contribute(builder: Info.Builder) {
        builder.withDetail(
            plugin.descriptor.id,
            mapOf("version" to plugin.descriptor.version, "format" to "AnyTone CPS CSV export (ZIP)", "maxFileBytes" to datafill.maxFileBytes, "maxUnpackedBytes" to datafill.maxUnpackedBytes),
        )
    }
}
