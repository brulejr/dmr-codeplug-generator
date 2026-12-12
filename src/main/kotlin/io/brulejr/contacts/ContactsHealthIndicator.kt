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

package io.brulejr.contacts

import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import java.nio.file.Files

/**
 * Down when the cache directory cannot be written. A failed download leaves it up, since the
 * cached copy is still used; the details show each list's age and last error.
 */
class ContactsHealthIndicator(private val contactsService: ContactsService) : HealthIndicator {

    override fun health(): Health {
        val dir = contactsService.datafill().cacheDir
        val writable = try {
            Files.createDirectories(dir)
            Files.isWritable(dir)
        } catch (_: Exception) {
            false
        }
        val builder = if (writable) Health.up() else Health.down().withDetail("cacheDir", "not writable")
        val caches = contactsService.status().associate { status ->
            status.pluginId to buildMap {
                put("present", status.present)
                put("fresh", status.fresh)
                status.downloadedAt?.let { put("downloadedAt", it.toString()) }
                status.lastError?.let { put("lastError", it) }
            }
        }
        return builder.withDetail("caches", caches).build()
    }
}
