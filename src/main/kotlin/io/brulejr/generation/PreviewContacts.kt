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

package io.brulejr.generation

import java.time.Instant

/**
 * The recipe's DMR contacts in the codeplug preview (ADR-0032), counted in the cached list
 * without downloading it.
 *
 * @property sourceLoaded whether the recipe's contact source is loaded
 * @property matching the contacts that pass the recipe's countries and regions; null when the
 *   list is not downloaded yet or its source is not loaded
 * @property downloadedAt when the counted list was downloaded
 * @property targets what each of the recipe's radios gets, in the recipe's order
 */
data class PreviewContacts(
    val countries: List<String>,
    val regions: List<String>,
    val sourceLoaded: Boolean,
    val matching: Int?,
    val downloadedAt: Instant?,
    val targets: List<PreviewContactTarget>,
)
