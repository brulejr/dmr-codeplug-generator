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

import io.brulejr.pluginapi.Plugin
import io.brulejr.pluginapi.ir.PrivateContact
import java.io.InputStream

/**
 * A source of private contacts (the DMR user list), never stored in the database
 * (ADR-0003, ADR-0025). The core downloads [download] into its cache; the plugin only parses.
 */
interface ContactSourcePlugin : Plugin {
    val download: ContactDownload

    /**
     * The contacts in [input] that [filter] keeps, read lazily: nothing may hold the whole file.
     * The caller closes [input] once it has consumed the sequence. Rows that are not a valid
     * contact are skipped, each reported to [skipped] with the reason.
     *
     * @throws IllegalArgumentException if [input] is not in the expected format at all
     */
    fun read(input: InputStream, filter: ContactFilter, skipped: (String) -> Unit = {}): Sequence<PrivateContact>
}
