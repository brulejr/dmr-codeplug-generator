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

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize
import org.springframework.validation.annotation.Validated
import java.nio.file.Path
import java.time.Duration
import java.time.ZoneId

/**
 * @property uploadDir where uploaded files are kept with their runs (the `uploads` volume)
 * @property maxUploadSize largest accepted upload (PLAN.md §6.3); the multipart limit in
 *   `application.yml` must allow at least this much
 * @property runHistory how many recent runs a source's page shows
 * @property maxWarnings how many warnings a run keeps; the rest are counted
 * @property defaultSchedule the cron schedule a new feed source gets (ADR-0026)
 * @property scheduleZone the time zone schedules are read in
 * @property minScheduleInterval the shortest time a schedule may leave between runs, so a
 *   typo cannot hammer a public service
 * @property connectTimeout how long a feed request waits for the connection
 * @property readTimeout how long a feed request waits for the answer to start
 */
@Validated
@ConfigurationProperties(prefix = "dmr.ingest")
data class IngestDatafill(
    @field:NotNull
    val uploadDir: Path = Path.of("data", "uploads"),
    val maxUploadSize: DataSize = DataSize.ofMegabytes(5),
    @field:Min(1) @field:Max(500)
    val runHistory: Int = 20,
    @field:Min(10) @field:Max(10_000)
    val maxWarnings: Int = 500,
    @field:NotBlank
    val defaultSchedule: String = "0 0 6 * * *",
    @field:NotNull
    val scheduleZone: ZoneId = ZoneId.of("UTC"),
    @field:NotNull
    val minScheduleInterval: Duration = Duration.ofHours(1),
    @field:NotNull
    val connectTimeout: Duration = Duration.ofSeconds(10),
    @field:NotNull
    val readTimeout: Duration = Duration.ofMinutes(2),
)
