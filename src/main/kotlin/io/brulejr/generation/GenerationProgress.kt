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

import org.springframework.http.MediaType
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Progress of running generations, in memory, streamed to their pages over SSE (PLAN.md §5.7).
 * Each message is an HTML fragment for the page's progress area; the last one makes the page
 * reload its result panel, then a `done` event closes the stream. A page that connects after a
 * run finished, or after a restart, gets that last message at once.
 */
class GenerationProgress {

    private class Live {
        var latest: ProgressEvent? = null
        val emitters = mutableListOf<SseEmitter>()
    }

    private val live = ConcurrentHashMap<Long, Live>()

    fun started(runId: Long) {
        live[runId] = Live()
    }

    fun publish(runId: Long, event: ProgressEvent) {
        val run = live[runId] ?: return
        synchronized(run) {
            run.latest = event
            run.emitters.removeAll { !send(it, fragment(event)) }
        }
    }

    fun finished(runId: Long) {
        val run = live.remove(runId) ?: return
        synchronized(run) {
            run.emitters.forEach { finish(it, runId) }
            run.emitters.clear()
        }
    }

    fun subscribe(runId: Long): SseEmitter {
        val emitter = SseEmitter(TIMEOUT_MS)
        val run = live[runId]
        if (run == null) {
            finish(emitter, runId)
            return emitter
        }
        synchronized(run) {
            if (live[runId] !== run) {
                finish(emitter, runId)
            } else {
                run.latest?.let { send(emitter, fragment(it)) }
                run.emitters += emitter
            }
        }
        emitter.onCompletion { synchronized(run) { run.emitters.remove(emitter) } }
        emitter.onTimeout { emitter.complete() }
        return emitter
    }

    fun running(): Int = live.size

    private fun finish(emitter: SseEmitter, runId: Long) {
        send(emitter, reload(runId))
        try {
            emitter.send(SseEmitter.event().name("done").data(""))
            emitter.complete()
        } catch (_: IOException) {
            emitter.completeWithError(IllegalStateException("the page went away"))
        } catch (_: IllegalStateException) {
            // already completed
        }
    }

    private fun send(emitter: SseEmitter, html: String): Boolean = try {
        emitter.send(SseEmitter.event().data(html, MediaType.TEXT_HTML))
        true
    } catch (_: IOException) {
        false
    } catch (_: IllegalStateException) {
        false
    }

    companion object {
        private const val TIMEOUT_MS = 10 * 60 * 1000L

        /** Makes the page fetch its result panel in place of the progress area. */
        fun reload(runId: Long): String =
            "<div hx-get=\"/generations/$runId/panel\" hx-trigger=\"load\" hx-target=\"#run-panel\" hx-swap=\"outerHTML\"></div>"

        fun fragment(event: ProgressEvent): String {
            val percent = event.percent.coerceIn(0, 100)
            return "<div class=\"progress\" role=\"progressbar\" aria-label=\"Generation progress\" aria-valuenow=\"$percent\" " +
                "aria-valuemin=\"0\" aria-valuemax=\"100\"><div class=\"progress-bar progress-bar-striped progress-bar-animated\" " +
                "style=\"width: $percent%\"></div></div>" +
                "<div class=\"small text-body-secondary mt-2\">${ReportHtml.esc(event.message)}</div>"
        }
    }
}
