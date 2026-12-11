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

import io.brulejr.catalog.CatalogService
import io.brulejr.ingest.IngestService
import io.brulejr.plugin.PluginService
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * The dashboard: a view over the pool, the sources and the plugins. It has no settings and no
 * state of its own, so no `*Datafill`, health indicator or info contributor (ADR-0020).
 */
@Configuration(proxyBeanMethods = false)
class DashboardConfiguration {

    @Bean
    fun dashboardService(catalogService: CatalogService, ingestService: IngestService, pluginService: PluginService): DashboardService =
        DashboardService(catalogService, ingestService, pluginService)
}
