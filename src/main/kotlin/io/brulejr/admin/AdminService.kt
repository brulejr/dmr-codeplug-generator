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

package io.brulejr.admin

import io.brulejr.account.Account
import io.brulejr.generation.GenerationService
import io.brulejr.ingest.IngestService
import io.brulejr.plugin.PluginService
import io.brulejr.plugin.PluginSwitch
import org.springframework.scheduling.support.CronExpression
import java.time.Clock
import java.time.ZonedDateTime

/**
 * What the admin pages show (ADR-0035, ADR-0036): every account, the shared sources' schedules,
 * artifact retention and the plugins' switches. Changes go through the features that own the data.
 */
class AdminService(
    private val repository: AdminRepository,
    private val ingestService: IngestService,
    private val generationService: GenerationService,
    private val pluginService: PluginService,
    private val clock: Clock,
) {

    /** Every loaded plugin with its switch, by kind and then name. */
    fun plugins(): List<PluginSwitch> = pluginService.switches().sortedWith(compareBy({ it.descriptor.kind }, { it.descriptor.name }))

    /**
     * Switches a plugin on or off for everyone (ADR-0037).
     *
     * @throws NoSuchElementException if no plugin has that id
     * @throws IllegalArgumentException when switching off a required plugin
     */
    fun switchPlugin(admin: Account, id: String, enabled: Boolean): PluginSwitch {
        pluginService.switch(id, enabled, admin.id)
        return pluginService.switches().first { it.descriptor.id == id }
    }

    fun users(): List<AdminUser> = repository.users()

    /** The shared sources, as [admin] sees them, with when each schedule runs next. */
    fun schedules(admin: Account): List<AdminSchedule> {
        val zone = ingestService.datafill().scheduleZone
        val now = ZonedDateTime.now(clock.withZone(zone))
        return ingestService.sources(admin).filter { it.source.shared }.map { listing ->
            val source = listing.source
            AdminSchedule(
                sourceId = source.id,
                name = source.name,
                pluginName = listing.pluginName,
                schedule = source.schedule,
                enabled = source.enabled,
                nextRun = source.schedule?.let { cron -> runCatching { CronExpression.parse(cron).next(now)?.toInstant() }.getOrNull() },
                lastRun = listing.lastRun,
            )
        }
    }

    fun retention(): AdminRetention =
        AdminRetention(
            retention = generationService.datafill().retention,
            usage = generationService.artifactUsage(),
            lastPurge = generationService.lastPurge(),
            nextPurge = generationService.nextPurge(),
        )
}
