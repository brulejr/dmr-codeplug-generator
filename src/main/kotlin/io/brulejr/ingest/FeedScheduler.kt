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

import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.support.CronExpression
import org.springframework.scheduling.support.CronTrigger
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture

/**
 * Starts feed runs on their sources' schedules (ADR-0026): one cron trigger per scheduled
 * source, in [zone]. A run missed while the application was down is not made up.
 */
class FeedScheduler(private val taskScheduler: TaskScheduler, private val zone: ZoneId) {
    private val planned = ConcurrentHashMap<Long, ScheduledFuture<*>>()

    /** Runs [action] on [cron] for the source, replacing its earlier schedule; null cancels it. */
    fun plan(sourceId: Long, cron: String?, action: Runnable) {
        planned.remove(sourceId)?.cancel(false)
        if (cron == null) return
        taskScheduler.schedule(action, CronTrigger(cron, zone))?.let { planned[sourceId] = it }
    }

    fun cancel(sourceId: Long) = plan(sourceId, null) {}

    fun scheduled(): Int = planned.size

    companion object {
        /**
         * Why [cron] is not an acceptable schedule, or null when it is: a Spring cron expression
         * (six fields, seconds first) whose runs are at least [minInterval] apart.
         */
        fun problem(cron: String, zone: ZoneId, minInterval: Duration): String? {
            val expression = try {
                CronExpression.parse(cron)
            } catch (e: IllegalArgumentException) {
                return "is not a cron expression (six fields: second minute hour day month weekday, such as 0 0 6 * * *)"
            }
            // Sample the next runs: enough to catch a schedule that fires in bursts.
            var previous = expression.next(ZonedDateTime.now(zone)) ?: return "never runs"
            repeat(50) {
                val next = expression.next(previous) ?: return null
                if (Duration.between(previous, next) < minInterval) return "runs more often than every ${describe(minInterval)}"
                previous = next
            }
            return null
        }

        private fun describe(interval: Duration): String = when {
            interval.toHours() > 0 && interval.toMinutesPart() == 0 -> "${interval.toHours()} hour${if (interval.toHours() == 1L) "" else "s"}"
            interval.toMinutes() > 0 && interval.toSecondsPart() == 0 -> "${interval.toMinutes()} minutes"
            else -> "${interval.seconds} seconds"
        }
    }
}
