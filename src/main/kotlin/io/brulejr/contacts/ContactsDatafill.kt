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

import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated
import java.nio.file.Path
import java.time.Duration

/**
 * @property cacheDir where downloaded contact lists are kept (the `contacts-cache` volume)
 * @property cacheTtl how old a cached list may be before the next use downloads it again
 * @property contactUrl how the operators of a contact source can reach whoever runs this
 *   instance; sent in the User-Agent of every download (PLAN.md §7)
 * @property connectTimeout how long to wait for a source to accept the connection
 * @property downloadTimeout how long a whole download may take
 */
@Validated
@ConfigurationProperties(prefix = "dmr.contacts")
data class ContactsDatafill(
    @field:NotNull
    val cacheDir: Path = Path.of("data", "contacts-cache"),
    @field:NotNull
    val cacheTtl: Duration = Duration.ofHours(6),
    @field:Pattern(regexp = "^https?://\\S+$", message = "must be an http(s) URL")
    val contactUrl: String = "https://github.com/brulejr/dmr-codeplug-generator",
    @field:NotNull
    val connectTimeout: Duration = Duration.ofSeconds(10),
    @field:NotNull
    val downloadTimeout: Duration = Duration.ofMinutes(5),
)
