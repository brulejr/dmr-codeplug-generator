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

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * The CSV files the import reads from a zipped AnyTone CPS export folder (ADR-0041), by file
 * name in upper case (`CHANNEL.CSV`). Files are found by name wherever they sit in the ZIP, so a
 * zipped folder and zipped files both read; every other file, such as the large
 * `DigitalContactList.CSV`, is skipped without being unpacked. Text is UTF-8 when it is valid
 * UTF-8, and otherwise Windows-1252, which is what the Windows CPS writes.
 */
class AnytoneExport private constructor(val files: Map<String, String>) {

    operator fun get(name: String): String? = files[name.uppercase()]

    companion object {
        private val WINDOWS_1252: Charset = Charset.forName("windows-1252")

        /**
         * Reads the files named in [wanted] from [input], a ZIP, holding at most
         * [maxUnpackedBytes] of their text in all.
         *
         * @throws IllegalArgumentException when it is not a ZIP, holds no CSV file or unpacks to
         *   more than the limit
         */
        fun read(input: InputStream, wanted: Set<String>, maxUnpackedBytes: Int, warn: (String, Int?) -> Unit): AnytoneExport {
            val names = wanted.map { it.uppercase() }.toSet()
            var csvFiles = 0
            val files = linkedMapOf<String, String>()
            var total = 0L
            var entries = 0
            try {
                ZipInputStream(input).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        entries++
                        val path = entry.name.replace('\\', '/')
                        val name = path.substringAfterLast('/').uppercase()
                        if (entry.isDirectory || path.startsWith("__MACOSX/") || !name.endsWith(".CSV")) continue
                        csvFiles++
                        if (name !in names) continue
                        val bytes = unpack(zip, maxUnpackedBytes - total)
                        total += bytes.size
                        if (name in files) {
                            warn("the ZIP holds ${entry.name} more than once; the first one is read", null)
                            continue
                        }
                        files[name] = decode(bytes).removePrefix("﻿")
                    }
                }
            } catch (e: ZipException) {
                throw IllegalArgumentException("the file is not a readable ZIP: ${e.message}")
            }
            require(entries > 0) { "the file is not a ZIP of a CPS export folder" }
            require(csvFiles > 0) { "the ZIP holds no .CSV files; zip the folder the CPS exported to" }
            return AnytoneExport(files)
        }

        private fun unpack(zip: ZipInputStream, budget: Long): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = zip.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                require(out.size() <= budget) { "the ZIP's CSV files are larger than the import reads once unpacked" }
            }
            return out.toByteArray()
        }

        private fun decode(bytes: ByteArray): String = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            String(bytes, WINDOWS_1252)
        }
    }
}
