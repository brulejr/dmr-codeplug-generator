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

package io.brulejr.ingest

import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import java.nio.file.Files

/** Down when uploads cannot be stored; shows the sources and the last day's runs by status. */
class IngestHealthIndicator(private val ingestService: IngestService) : HealthIndicator {

    override fun health(): Health {
        val dir = ingestService.datafill().uploadDir
        val writable = try {
            Files.createDirectories(dir)
            Files.isWritable(dir)
        } catch (_: Exception) {
            false
        }
        val builder = if (writable) Health.up() else Health.down().withDetail("uploadDir", "not writable")
        // A failing feed keeps its last good data in the pool, so it is reported, not DOWN (ADR-0026).
        return builder
            .withDetail("sources", ingestService.countSources())
            .withDetail("scheduledFeeds", ingestService.scheduledFeeds())
            .withDetail("failedFeeds", ingestService.failedFeeds())
            .withDetail("runsLastDay", ingestService.recentRunCounts())
            .build()
    }
}
