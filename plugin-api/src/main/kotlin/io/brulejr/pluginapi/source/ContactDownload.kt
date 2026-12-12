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

package io.brulejr.pluginapi.source

/**
 * The bulk file a contact source reads, which the core downloads and caches (ADR-0003,
 * ADR-0025).
 *
 * @property url where the file is fetched from, over HTTP(S)
 * @property fileName the cached file's name, unique among contact sources
 */
data class ContactDownload(val url: String, val fileName: String) {
    init {
        require(url.startsWith("https://") || url.startsWith("http://")) { "contact download url '$url' must be http(s)" }
        require(FILE_NAME.matches(fileName)) { "contact file name '$fileName' must be a plain file name" }
    }

    private companion object {
        val FILE_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")
    }
}
