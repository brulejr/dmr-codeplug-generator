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

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotNull
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated
import java.nio.file.Path
import java.time.Duration

/**
 * @property artifactDir where generated ZIPs are kept (the `artifacts` volume)
 * @property maxConcurrent how many generations run at once; later ones wait their turn
 * @property retention how long a ZIP is kept before the daily purge removes it
 * @property history how many recent runs the generations page shows
 * @property previewChannelRows how many channels the recipe page's codeplug preview lists before
 *   it shows the remaining zones by their counts only (ADR-0032)
 * @property editorPageRows how many channels the codeplug editor sends at a time; the next ones
 *   load as its grid scrolls (ADR-0045)
 */
@Validated
@ConfigurationProperties(prefix = "dmr.generation")
data class GenerationDatafill(
    @field:NotNull
    val artifactDir: Path = Path.of("data", "artifacts"),
    @field:Min(1) @field:Max(16)
    val maxConcurrent: Int = 2,
    @field:NotNull
    val retention: Duration = Duration.ofDays(7),
    @field:Min(1) @field:Max(500)
    val history: Int = 50,
    @field:Min(1) @field:Max(20_000)
    val previewChannelRows: Int = 2_000,
    @field:Min(10) @field:Max(2_000)
    val editorPageRows: Int = 100,
)
