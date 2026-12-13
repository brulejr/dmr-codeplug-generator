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

package io.brulejr.plugins.target.anytonecps

import io.brulejr.pluginapi.target.TargetFile
import java.io.OutputStream
import java.util.zip.ZipInputStream

/**
 * A ZIP of a GD-168 CPS export folder, uploaded as the target's base (ADR-0033). Its `.LST`
 * names the files and their numbers; [copy] streams one of its files out unchanged.
 *
 * @property entries the `.LST`'s files in order, as file number and name
 */
class BaseExport private constructor(private val file: TargetFile, private val folder: String, val entries: List<Pair<Int, String>>) {

    /** Copies the export's file [name] (any case) to [out] and returns true, or returns false when the ZIP lacks it. */
    fun copy(name: String, out: () -> OutputStream): Boolean {
        val wanted = (folder + name).lowercase()
        ZipInputStream(file.open()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                if (!entry.isDirectory && entry.name.lowercase() == wanted) {
                    out().use { target ->
                        val buffer = ByteArray(BUFFER)
                        var total = 0L
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > MAX_FILE_BYTES) throw IllegalArgumentException("the base export's $name is larger than ${MAX_FILE_BYTES / MEGABYTE} MB")
                            target.write(buffer, 0, read)
                        }
                    }
                    return true
                }
            }
        }
        return false
    }

    companion object {
        private const val BUFFER = 64 * 1024
        private const val MEGABYTE = 1024L * 1024
        private const val MAX_FILE_BYTES = 64 * MEGABYTE
        private val ENTRY = Regex("""^\s*(\d+)\s*,\s*"?([^"]+?)"?\s*$""")

        /** The export in [file], or null when the ZIP holds no `.LST` (the first one, by name, when several). */
        fun read(file: TargetFile): BaseExport? {
            var lstName: String? = null
            var lstText: String? = null
            ZipInputStream(file.open()).use { zip ->
                generateSequence { zip.nextEntry }
                    .filter { !it.isDirectory && it.name.lowercase().endsWith(".lst") && !it.name.startsWith("__MACOSX/") }
                    .forEach { entry ->
                        if (lstName == null || entry.name < lstName!!) {
                            lstName = entry.name
                            lstText = zip.readNBytes(MAX_LST_BYTES).toString(Charsets.ISO_8859_1)
                        }
                    }
            }
            val name = lstName ?: return null
            val entries = lstText.orEmpty().lines().drop(1).mapNotNull { line ->
                ENTRY.matchEntire(line)?.let { it.groupValues[1].toInt() to it.groupValues[2].trim() }
            }
            return BaseExport(file, name.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }, entries)
        }

        private const val MAX_LST_BYTES = 64 * 1024
    }
}
