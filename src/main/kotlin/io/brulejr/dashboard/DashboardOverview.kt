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

package io.brulejr.dashboard

import io.brulejr.catalog.PoolCounts
import io.brulejr.ingest.SourceListing
import io.brulejr.pluginapi.PluginDescriptor

/** Everything the dashboard shows one user. */
data class DashboardOverview(
    /** False while the profile lacks a callsign or DMR ID: generation needs both. */
    val profileComplete: Boolean,
    val pool: PoolCounts,
    val sources: List<SourceListing>,
    val plugins: List<PluginDescriptor>,
    /** Plugins `dmr.plugin.required` names that are not loaded. */
    val missingPlugins: List<String>,
) {
    /** Sources whose latest run failed. */
    val failedSources: Int get() = sources.count { it.lastRun?.status?.name == "FAILED" }
}
