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

import io.brulejr.plugin.PluginService
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.source.ContactFilter
import io.brulejr.pluginapi.source.ContactSourcePlugin
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The shared cache of downloaded contact lists (ADR-0003, ADR-0025). Each contact source's
 * declared download is kept as one file in [ContactsDatafill.cacheDir], fetched again only
 * when older than the TTL, one download per source at a time. When a download fails the older
 * file is used with a warning; with no file at all the list is unavailable. Contacts are read
 * from the file as a stream and never stored in the database.
 */
class ContactsService(
    private val pluginService: PluginService,
    private val httpClient: HttpClient,
    private val datafill: ContactsDatafill,
    private val clock: Clock,
    val userAgent: String,
) {
    private val locks = ConcurrentHashMap<String, ReentrantLock>()
    private val lastErrors = ConcurrentHashMap<String, String>()
    private val counts = ConcurrentHashMap<CountKey, Int>()

    fun datafill(): ContactsDatafill = datafill

    /** The cache state of every loaded contact source, by plugin id. */
    fun status(): List<ContactCacheStatus> = pluginService.contactSources()
        .sortedBy { it.descriptor.id }
        .map { status(it) }

    /**
     * Streams a source's contacts, filtered, from its cached file, downloading it first when
     * missing or older than the TTL. The sequence is only valid inside [block].
     *
     * @throws NoSuchElementException if no contact source has that id
     * @throws ContactsUnavailableException if there is neither a working download nor a cached file
     */
    fun <T> stream(pluginId: String, filter: ContactFilter, report: ReportSink, block: (Sequence<PrivateContact>) -> T): T {
        val plugin = contactSource(pluginId)
        val file = ensureCached(plugin, report)
        var skipped = 0
        val examples = mutableListOf<String>()
        val result = Files.newInputStream(file).buffered().use { input ->
            block(
                plugin.read(input, filter) { reason ->
                    skipped++
                    if (examples.size < MAX_SKIP_EXAMPLES) examples += reason
                },
            )
        }
        if (skipped > 0) {
            report.add(
                ReportEntry(
                    Severity.INFO, ReportStage.SELECT, "CONTACTS_SKIPPED", pluginId,
                    "$skipped rows of the contact list could not be read, e.g. ${examples.joinToString("; ")}",
                ),
            )
        }
        return result
    }

    /**
     * How many contacts of a source's cached list pass [countries] and [regions], for the recipe
     * page (ADR-0032). It never downloads: with no cached file it returns null. Counts are kept
     * per filter until the file changes.
     *
     * @throws NoSuchElementException if no contact source has that id
     */
    fun count(pluginId: String, countries: Set<String>, regions: Set<String>): ContactCount? {
        val plugin = contactSource(pluginId)
        val file = cacheFile(plugin)
        if (!Files.isRegularFile(file)) return null
        val downloadedAt = modified(file)
        val key = CountKey(pluginId, countries, regions, downloadedAt)
        val matching = counts[key] ?: Files.newInputStream(file).buffered().use { input ->
            plugin.read(input, ContactFilter(countries = countries, regions = regions)).count()
        }.also {
            if (counts.size >= MAX_COUNTS) counts.clear()
            counts[key] = it
        }
        return ContactCount(matching, downloadedAt)
    }

    /** The cached file of a source, downloading it first when needed (see [stream]). */
    fun ensureCached(plugin: ContactSourcePlugin, report: ReportSink): Path {
        val id = plugin.descriptor.id
        return locks.computeIfAbsent(id) { ReentrantLock() }.withLock {
            val file = cacheFile(plugin)
            if (isFresh(file)) return@withLock file
            try {
                download(plugin, file)
                lastErrors.remove(id)
                file
            } catch (e: Exception) {
                if (e is InterruptedException) Thread.currentThread().interrupt()
                val reason = e.message ?: e.javaClass.simpleName
                lastErrors[id] = reason
                if (Files.isRegularFile(file)) {
                    log.warn("Download of {} failed, using the cached copy: {}", id, reason)
                    report.add(
                        ReportEntry(
                            Severity.WARN, ReportStage.SELECT, "CONTACTS_STALE", id,
                            "the download failed ($reason); using the copy from ${modified(file)}",
                        ),
                    )
                    file
                } else {
                    throw ContactsUnavailableException("contacts from $id are unavailable: $reason", e)
                }
            }
        }
    }

    private fun status(plugin: ContactSourcePlugin): ContactCacheStatus {
        val file = cacheFile(plugin)
        val present = Files.isRegularFile(file)
        return ContactCacheStatus(
            pluginId = plugin.descriptor.id,
            url = plugin.download.url,
            fileName = plugin.download.fileName,
            present = present,
            downloadedAt = if (present) modified(file) else null,
            sizeBytes = if (present) Files.size(file) else null,
            fresh = isFresh(file),
            lastError = lastErrors[plugin.descriptor.id],
        )
    }

    private fun contactSource(id: String): ContactSourcePlugin =
        pluginService.contactSources().firstOrNull { it.descriptor.id == id }
            ?: throw NoSuchElementException("no contact source '$id'")

    private fun cacheFile(plugin: ContactSourcePlugin): Path = datafill.cacheDir.resolve(plugin.download.fileName)

    private fun isFresh(file: Path): Boolean =
        Files.isRegularFile(file) && Duration.between(modified(file), clock.instant()) < datafill.cacheTtl

    private fun modified(file: Path): Instant = Files.getLastModifiedTime(file).toInstant()

    /** Downloads to a temporary file beside the cache file, then moves it into place. */
    private fun download(plugin: ContactSourcePlugin, file: Path) {
        Files.createDirectories(datafill.cacheDir)
        val request = HttpRequest.newBuilder(URI.create(plugin.download.url))
            .timeout(datafill.downloadTimeout)
            .header("User-Agent", userAgent)
            .GET()
            .build()
        val temp = Files.createTempFile(datafill.cacheDir, plugin.download.fileName, ".part")
        try {
            log.info("Downloading contacts for {} from {}", plugin.descriptor.id, plugin.download.url)
            val response = httpClient.send(request, HttpResponse.BodyHandlers.ofFile(temp))
            if (response.statusCode() != 200) throw IOException("${plugin.download.url} answered HTTP ${response.statusCode()}")
            if (Files.size(temp) == 0L) throw IOException("${plugin.download.url} sent an empty file")
            Files.setLastModifiedTime(temp, FileTime.from(clock.instant()))
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    /** A count's filter and the cached file it was made from, by its time. */
    private data class CountKey(val pluginId: String, val countries: Set<String>, val regions: Set<String>, val downloadedAt: Instant)

    private companion object {
        const val MAX_SKIP_EXAMPLES = 3
        const val MAX_COUNTS = 64
        val log = LoggerFactory.getLogger(ContactsService::class.java)
    }
}
