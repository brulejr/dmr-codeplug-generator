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

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.ZoneId

class FeedSchedulerTest {
    private val utc = ZoneId.of("UTC")
    private val hour = Duration.ofHours(1)

    @Test
    fun `daily and hourly schedules are accepted`() {
        FeedScheduler.problem("0 0 6 * * *", utc, hour).shouldBeNull()
        FeedScheduler.problem("0 15 * * * *", utc, hour).shouldBeNull()
        FeedScheduler.problem("0 0 6 * * MON-FRI", utc, hour).shouldBeNull()
    }

    @Test
    fun `text that is not a cron expression is refused`() {
        FeedScheduler.problem("every morning", utc, hour).shouldNotBeNull() shouldContain "not a cron expression"
        FeedScheduler.problem("0 6 * * *", utc, hour).shouldNotBeNull() shouldContain "six fields"
    }

    @Test
    fun `a schedule that runs more often than the minimum is refused`() {
        FeedScheduler.problem("0 * * * * *", utc, hour).shouldNotBeNull() shouldContain "every 1 hour"
        // Two runs a minute apart once an hour still counts.
        FeedScheduler.problem("0 0,1 * * * *", utc, hour).shouldNotBeNull() shouldContain "more often"
        FeedScheduler.problem("0 */5 * * * *", utc, Duration.ofMinutes(10)).shouldNotBeNull() shouldContain "every 10 minutes"
    }

    @Test
    fun `a schedule that never fires is refused`() {
        FeedScheduler.problem("0 0 0 30 2 *", utc, hour).shouldNotBeNull() shouldContain "never runs"
    }
}
