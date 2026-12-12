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

import io.brulejr.pluginapi.report.Severity

/** `report.html` in the ZIP: the report on one self-contained page, readable without the app. */
object ReportHtml {

    fun render(report: GenerationReport): String = buildString {
        append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n")
        append("<title>").append(esc("Codeplug report: ${report.recipe}")).append("</title>\n")
        append("<style>")
        append("body{font-family:system-ui,sans-serif;margin:2rem;color:#212529}table{border-collapse:collapse;margin:1rem 0}")
        append("th,td{border:1px solid #dee2e6;padding:.3rem .6rem;text-align:left;vertical-align:top}th{background:#f8f9fa}")
        append(".WARN{color:#997404}.ERROR{color:#b02a37}")
        append("</style>\n</head>\n<body>\n")
        append("<h1>").append(esc(report.recipe)).append("</h1>\n")
        append("<p>Target ").append(esc(report.target)).append(", device profile ").append(esc(report.deviceProfile))
        append(". Generated ").append(esc(report.finishedAt.toString())).append(" (run ").append(report.runId).append(").</p>\n")
        append("<h2>Counts</h2>\n<table>\n")
        report.counts.forEach { (key, value) -> append("<tr><th>").append(esc(key)).append("</th><td>").append(value).append("</td></tr>\n") }
        append("</table>\n<h2>Files</h2>\n<ul>\n")
        report.files.forEach { append("<li>").append(esc(it)).append("</li>\n") }
        append("</ul>\n<h2>Entries</h2>\n")
        if (report.entries.isEmpty()) {
            append("<p>None: every selected record became channels unchanged.</p>\n")
        } else {
            append("<table>\n<tr><th>Severity</th><th>Stage</th><th>Code</th><th>Subject</th><th>Detail</th></tr>\n")
            report.shownEntries().forEach { entry ->
                append("<tr class=\"").append(entry.severity.name).append("\"><td>").append(severity(entry.severity))
                append("</td><td>").append(esc(entry.stage)).append("</td><td>").append(esc(entry.code))
                append("</td><td>").append(esc(entry.subject)).append("</td><td>").append(esc(entry.detail.orEmpty())).append("</td></tr>\n")
            }
            append("</table>\n")
            val hidden = report.hiddenCounts()
            if (hidden.isNotEmpty()) {
                append("<p>Only the first ").append(GenerationReport.SHOWN_PER_CODE).append(" entries of each code are shown here; ")
                append(hidden.entries.joinToString(", ") { (code, n) -> "${esc(code)} has $n more" })
                append(". <code>report.json</code> holds them all.</p>\n")
            }
        }
        append("</body>\n</html>\n")
    }

    private fun severity(severity: Severity) = severity.name.lowercase()

    fun esc(text: String): String = buildString {
        text.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }
}
