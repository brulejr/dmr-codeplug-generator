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

import io.brulejr.catalog.CatalogService
import io.brulejr.contacts.ContactsConfiguration
import io.brulejr.contacts.ContactsDatafill
import io.brulejr.plugin.PluginService
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.net.http.HttpClient
import java.time.Clock

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IngestDatafill::class)
class IngestConfiguration {

    @Bean
    fun ingestRepository(jdbcClient: JdbcClient, jsonMapper: JsonMapper): IngestRepository = IngestRepository(jdbcClient, jsonMapper)

    /**
     * The application's [io.brulejr.pluginapi.source.SourceHttp], with the same User-Agent as
     * the contact cache (PLAN.md §7).
     */
    @Bean
    fun feedHttp(ingestDatafill: IngestDatafill, contactsDatafill: ContactsDatafill): FeedHttp = FeedHttp(
        FeedHttp.client(ingestDatafill.connectTimeout, HttpClient.Redirect.NORMAL),
        FeedHttp.client(ingestDatafill.connectTimeout, HttpClient.Redirect.NEVER),
        ContactsConfiguration.userAgent(contactsDatafill.contactUrl),
        ingestDatafill.readTimeout,
    )

    /** Fires the feeds' schedules and runs them: one instance of the application (PLAN.md §10). */
    @Bean(destroyMethod = "shutdown")
    fun ingestTaskScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 2
        setThreadNamePrefix("feed-")
        initialize()
    }

    @Bean
    fun feedScheduler(ingestTaskScheduler: ThreadPoolTaskScheduler, ingestDatafill: IngestDatafill): FeedScheduler =
        FeedScheduler(ingestTaskScheduler, ingestDatafill.scheduleZone)

    @Bean
    fun ingestService(
        ingestRepository: IngestRepository,
        catalogService: CatalogService,
        pluginService: PluginService,
        ingestDatafill: IngestDatafill,
        transactionTemplate: TransactionTemplate,
        clock: Clock,
        feedHttp: FeedHttp,
        feedScheduler: FeedScheduler,
        ingestTaskScheduler: ThreadPoolTaskScheduler,
    ): IngestService = IngestService(
        ingestRepository, catalogService, pluginService, ingestDatafill, transactionTemplate, clock,
        feedHttp, feedScheduler, ingestTaskScheduler,
    )

    /** Runs still marked RUNNING at startup were cut short by a restart; then the feeds' schedules start. */
    @Bean
    fun ingestStartup(ingestService: IngestService): ApplicationRunner = ApplicationRunner {
        ingestService.failInterruptedRuns()
        ingestService.scheduleFeeds()
    }

    @Bean
    fun ingestHealthIndicator(ingestService: IngestService): IngestHealthIndicator = IngestHealthIndicator(ingestService)

    @Bean
    fun ingestInfoContributor(ingestService: IngestService): IngestInfoContributor = IngestInfoContributor(ingestService)
}
