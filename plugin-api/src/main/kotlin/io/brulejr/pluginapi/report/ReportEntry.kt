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

package io.brulejr.pluginapi.report

/**
 * One line of a generation report (PLAN.md §5.7): every change to the codeplug that the user
 * did not ask for, and every problem.
 *
 * @property stage see [ReportStage]
 * @property code UPPER_SNAKE_CASE, e.g. `NAME_TRUNCATED`
 * @property subject what it is about, e.g. a channel name
 */
data class ReportEntry(
    val severity: Severity,
    val stage: String,
    val code: String,
    val subject: String,
    val detail: String? = null,
) {
    init {
        require(CODE.matches(code)) { "report code '$code' must be UPPER_SNAKE_CASE" }
        require(stage.isNotBlank()) { "report entry $code needs a stage" }
    }

    private companion object {
        val CODE = Regex("^[A-Z][A-Z0-9]*(_[A-Z0-9]+)*$")
    }
}
