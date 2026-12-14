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

import io.brulejr.account.Account
import io.brulejr.catalog.BatchOrigin
import io.brulejr.catalog.CatalogService
import io.brulejr.plugin.ParameterResult
import io.brulejr.plugin.PluginService
import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.SourceTerms
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.source.SourceHttp
import io.brulejr.pluginapi.source.SourceHttpException
import io.brulejr.pluginapi.source.SourcePlugin
import io.brulejr.pluginapi.source.StoragePolicy
import org.slf4j.LoggerFactory
import org.springframework.security.access.AccessDeniedException
import org.springframework.transaction.support.TransactionTemplate
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * Sources and their runs (PLAN.md §5.3, ADR-0019, ADR-0026). A user sees shared sources and
 * their own; changes a source only if it is theirs, or shared and they are an admin.
 *
 * - An upload runs at once, in the request: the plugin reads the stored file, and the catalog
 *   merges the result as a complete snapshot of the source (ADR-0012).
 * - A feed (a stored source that takes no upload) is shared, created by admins, and runs on
 *   its schedule or with "Run now", in the background on [executor]; its result is merged
 *   with the feed rule for misses.
 *
 * A source has one run at a time.
 */
class IngestService(
    private val repository: IngestRepository,
    private val catalogService: CatalogService,
    private val pluginService: PluginService,
    private val datafill: IngestDatafill,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
    private val http: SourceHttp,
    private val feedScheduler: FeedScheduler,
    private val executor: Executor,
) {
    private val log = LoggerFactory.getLogger(IngestService::class.java)
    private val running: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    fun sources(viewer: Account): List<SourceListing> {
        val sources = repository.visibleSources(viewer.id!!)
        val lastRuns = repository.lastRuns(sources.map { it.id })
        return sources.map { SourceListing(it, pluginName(it), lastRuns[it.id], pluginOn(it), sharedBy(viewer, it)) }
    }

    /** @throws NoSuchElementException if the viewer cannot see it */
    fun source(viewer: Account, id: Long): Source =
        repository.visibleSource(viewer.id!!, id) ?: throw NoSuchElementException("no source $id")

    /** The credit a source's plugin asks for, if any. */
    fun pluginTerms(source: Source): SourceTerms? = pluginService.descriptor(source.pluginId)?.terms

    /** The display name of a source's plugin, or its id when the plugin is not loaded. */
    fun pluginName(source: Source): String = pluginService.descriptor(source.pluginId)?.name ?: source.pluginId

    fun runs(viewer: Account, id: Long): List<SourceRun> = repository.runs(source(viewer, id).id, datafill.runHistory)

    fun canChange(viewer: Account, source: Source): Boolean = source.ownerId == viewer.id || (source.shared && viewer.admin)

    /** The owner's username when [source] is someone else's private source shared with [viewer]; null otherwise. */
    fun sharedBy(viewer: Account, source: Source): String? =
        if (source.ownerId != null && source.ownerId != viewer.id) source.ownerName ?: "another user" else null

    /** Whether [viewer] can share [source]: only the owner of a private source (ADR-0038). */
    fun canShare(viewer: Account, source: Source): Boolean = source.ownerId != null && source.ownerId == viewer.id

    /**
     * The usernames the viewer's private source is shared with.
     *
     * @throws AccessDeniedException if it is not the viewer's own private source
     */
    fun shares(viewer: Account, id: Long): List<String> = repository.shares(ownSource(viewer, id).id)

    /**
     * Shares the viewer's private source read-only with the user called [username] (ADR-0038).
     * Returns the usernames it is now shared with.
     *
     * @throws IllegalArgumentException when no one, or more than one account, has that username, or it is the viewer
     * @throws AccessDeniedException if it is not the viewer's own private source
     */
    fun share(viewer: Account, id: Long, username: String): List<String> {
        val source = ownSource(viewer, id)
        val name = username.trim()
        require(name.isNotEmpty()) { "Give the username to share with." }
        val accounts = repository.accountIds(name)
        require(accounts.isNotEmpty()) { "No one called $name has logged in yet." }
        require(accounts.size == 1) { "More than one account is called $name." }
        require(accounts.single() != viewer.id) { "The source is already yours." }
        repository.share(source.id, accounts.single(), Instant.now(clock))
        return repository.shares(source.id)
    }

    /** Stops sharing the viewer's private source with [username]; returns who it is still shared with. */
    fun unshare(viewer: Account, id: Long, username: String): List<String> {
        val source = ownSource(viewer, id)
        repository.accountIds(username).forEach { repository.unshare(source.id, it) }
        return repository.shares(source.id)
    }

    private fun ownSource(viewer: Account, id: Long): Source {
        val source = source(viewer, id)
        if (!canShare(viewer, source)) throw AccessDeniedException("source $id is not yours to share")
        return source
    }

    /** Stored source plugins that take an uploaded file: anyone can create private sources of them. */
    fun uploadPlugins(): List<PluginDescriptor> =
        pluginService.sources().filter { it.storagePolicy == StoragePolicy.PERSIST && takesUpload(it.descriptor) }.map { it.descriptor }

    /** Stored source plugins that fetch from the network: shared feeds, which admins create. */
    fun feedPlugins(): List<PluginDescriptor> =
        pluginService.sources().filter { it.storagePolicy == StoragePolicy.PERSIST && !takesUpload(it.descriptor) }.map { it.descriptor }

    fun isFeed(pluginId: String?): Boolean = feedPlugins().any { it.id == pluginId }

    /** The kinds of source [viewer] can create: upload sources, and the feeds for an admin. */
    fun creatablePlugins(viewer: Account): List<PluginDescriptor> =
        (uploadPlugins() + if (viewer.admin) feedPlugins() else emptyList()).filter { pluginService.isEnabled(it.id) }

    /** Whether the source's plugin is on (ADR-0037); an off plugin's sources are kept but do not run. */
    fun pluginOn(source: Source): Boolean = pluginService.isEnabled(source.pluginId)

    /** Whether the source has a run going now. */
    fun isRunning(id: Long): Boolean = id in running

    /**
     * Creates a source: a private one of an upload kind, or (for an admin) a shared feed with
     * a schedule.
     */
    fun create(viewer: Account, form: SourceForm): SourceCreation {
        val feed = isFeed(form.pluginId)
        val ownerId = if (feed) null else viewer.id
        val name = form.name?.trim().orEmpty()
        val errors = linkedMapOf<String, String>()
        when {
            name.isEmpty() -> errors["name"] = "is required"
            name.length > 100 -> errors["name"] = "must be at most 100 characters"
            repository.nameTaken(ownerId, name) ->
                errors["name"] = if (feed) "is already used by another shared source" else "is already used by another of your sources"
        }
        val pluginKnown = creatablePlugins(viewer).any { it.id == form.pluginId }
        if (!pluginKnown) {
            errors["pluginId"] = when {
                form.pluginId != null && pluginService.descriptor(form.pluginId) != null && !pluginService.isEnabled(form.pluginId) -> "is switched off by an admin"
                feed -> "is a shared feed, which only admins create"
                else -> "is not a source you can create"
            }
        }
        val priority = form.priority ?: 0
        if (priority !in PRIORITIES) errors["priority"] = "must be from ${PRIORITIES.first} to ${PRIORITIES.last}"
        val params = settings(form.params)
        if (pluginKnown) errors += parameterErrors(form.pluginId!!, params)
        val schedule = if (!feed) null else form.schedule?.trim().let { if (it == null) defaultSchedule(form.pluginId) else it.ifEmpty { null } }
        schedule?.let(::scheduleProblem)?.let { errors["schedule"] = it }
        if (errors.isNotEmpty()) return SourceCreation(null, errors)
        val id = repository.insertSource(form.pluginId!!, name, ownerId, priority, params, schedule, Instant.now(clock))
        val created = source(viewer, id)
        if (feed) plan(created)
        return SourceCreation(created, emptyMap())
    }

    /**
     * Changes a feed's schedule. Returns the errors by field; empty when it was saved, and then
     * the scheduler uses it at once.
     *
     * @throws IllegalArgumentException if the source is not a feed
     */
    fun updateSchedule(viewer: Account, id: Long, form: ScheduleForm): Map<String, String> {
        val source = source(viewer, id)
        if (!canChange(viewer, source)) throw AccessDeniedException("source $id is not yours to change")
        require(isFeed(source.pluginId)) { "source '${source.name}' takes uploaded files and has no schedule" }
        val schedule = form.schedule?.trim()?.ifEmpty { null }
        schedule?.let(::scheduleProblem)?.let { return mapOf("schedule" to it) }
        repository.updateSchedule(id, schedule, form.enabled)
        plan(source(viewer, id))
        return emptyMap()
    }

    /** The schedule a new feed of [pluginId] starts with: the plugin's own, or the application's default. */
    fun defaultSchedule(pluginId: String?): String =
        pluginService.sources().firstOrNull { it.descriptor.id == pluginId }?.defaultSchedule ?: datafill.defaultSchedule

    /** Why [cron] cannot be a schedule, or null. */
    fun scheduleProblem(cron: String): String? = FeedScheduler.problem(cron, datafill.scheduleZone, datafill.minScheduleInterval)

    /** Plans every scheduled feed; called once at startup. */
    fun scheduleFeeds(): Int {
        val feeds = repository.scheduledSources().filter { isFeed(it.pluginId) }
        feeds.forEach(::plan)
        return feeds.size
    }

    fun scheduledFeeds(): Int = feedScheduler.scheduled()

    private fun plan(source: Source) =
        feedScheduler.plan(source.id, source.schedule.takeIf { source.enabled }) { runScheduled(source.id) }

    /** A scheduled start: the source is read again, as it may have changed or gone since. */
    private fun runScheduled(id: Long) {
        val source = repository.sourceById(id)
        if (source == null) return feedScheduler.cancel(id)
        if (!source.enabled || source.schedule == null) return
        if (!pluginService.isEnabled(source.pluginId)) return skip(source)
        try {
            start(source, RunTrigger.SCHEDULE, null)
        } catch (e: RunInProgressException) {
            log.info("skipped the scheduled run of source {}: {}", id, e.message)
        } catch (e: Exception) {
            log.error("could not start the scheduled run of source {}", id, e)
        }
    }

    /**
     * Starts a feed run now; the returned run is still running. Its outcome is in the run
     * history when it finishes.
     *
     * @throws RunInProgressException if the source has a run going
     * @throws IllegalArgumentException if the source takes uploads instead
     */
    fun runNow(viewer: Account, id: Long): SourceRun {
        val source = source(viewer, id)
        if (!canChange(viewer, source)) throw AccessDeniedException("source $id is not yours to run")
        pluginService.requireEnabled(source.pluginId)
        require(isFeed(source.pluginId)) { "source '${source.name}' takes uploaded files; upload one to run it" }
        return start(source, RunTrigger.MANUAL, viewer.id)
    }

    private fun start(source: Source, trigger: RunTrigger, startedBy: Long?): SourceRun {
        val plugin = plugin(source)
        if (!running.add(source.id)) throw RunInProgressException(source.name)
        val runId = try {
            repository.insertRun(source.id, trigger, startedBy, null, Instant.now(clock))
        } catch (e: Exception) {
            running.remove(source.id)
            throw e
        }
        try {
            executor.execute {
                try {
                    execute(source, plugin, runId, null)
                } finally {
                    running.remove(source.id)
                }
            }
        } catch (e: Exception) {
            running.remove(source.id)
            return fail(runId, emptyList(), e)
        }
        return repository.run(runId)
    }

    /** Records a scheduled run that did not happen because the source's plugin is switched off. */
    private fun skip(source: Source) {
        val now = Instant.now(clock)
        val runId = repository.insertRun(source.id, RunTrigger.SCHEDULE, null, null, now)
        repository.finishRun(runId, RunStatus.SKIPPED, emptyMap(), emptyList(), "${pluginName(source)} is switched off by an admin", now)
        log.info("skipped the scheduled run of source {}: its plugin {} is switched off", source.id, source.pluginId)
    }

    /** Runs the plugin and merges what it found; a failed run leaves the pool as it was. */
    private fun execute(source: Source, plugin: SourcePlugin, runId: Long, upload: StoredUpload?): SourceRun {
        val context = try {
            RunContext(parameters(plugin, source), upload, repository.lastSuccess(source.id), datafill.maxWarnings, http)
        } catch (e: Exception) {
            return fail(runId, emptyList(), e)
        }
        try {
            val batch = plugin.fetch(context)
            val result = transactions.execute {
                catalogService.merge(batch, BatchOrigin(source.id, source.ownerId, runId, snapshot = upload != null))
            }!!
            val warnings = context.warnings() + result.warnings.map { RunWarning(message = it) }
            repository.finishRun(runId, RunStatus.SUCCEEDED, result.counts, warnings, null, Instant.now(clock))
        } catch (e: Exception) {
            return fail(runId, context.warnings(), e)
        }
        return repository.run(runId)
    }

    private fun plugin(source: Source): SourcePlugin =
        pluginService.sources().firstOrNull { it.descriptor.id == source.pluginId }
            ?: throw IllegalStateException("the plugin '${source.pluginId}' of source ${source.id} is not loaded")

    /** The file parameter of a source's plugin: what each run uploads. */
    fun uploadSpec(pluginId: String): ParameterSpec? =
        pluginService.descriptor(pluginId)?.parameters?.firstOrNull { it.type is ParameterType.Upload }

    /** The parameters a source of [pluginId] is set up with: all but the file each run uploads. */
    fun settingSpecs(pluginId: String?): List<ParameterSpec> =
        pluginId?.let { pluginService.descriptor(it) }?.parameters.orEmpty().filterNot { it.type is ParameterType.Upload }

    /**
     * Changes a source's settings. Returns the errors by `params.<key>`; empty when they were
     * saved, and then the next run uses them.
     */
    fun updateParameters(viewer: Account, id: Long, raw: Map<String, String>): Map<String, String> {
        val source = source(viewer, id)
        if (!canChange(viewer, source)) throw AccessDeniedException("source $id is not yours to change")
        val params = settings(raw)
        val errors = parameterErrors(source.pluginId, params)
        if (errors.isEmpty()) repository.updateParams(id, params)
        return errors
    }

    /** What is stored: the values given, trimmed, without the empty ones (which mean "the default"). */
    private fun settings(raw: Map<String, String>): Map<String, String> =
        raw.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }.toSortedMap()

    private fun parameterErrors(pluginId: String, params: Map<String, String>): Map<String, String> =
        when (val result = pluginService.parseParameters(pluginId, params)) {
            is ParameterResult.Valid -> emptyMap()
            is ParameterResult.Invalid -> result.errors.associate { "params.${it.key}" to it.message }
        }

    /** Deletes the source, its records, runs and stored uploads, and re-merges the rows it touched (ADR-0012). */
    fun delete(viewer: Account, id: Long) {
        val source = source(viewer, id)
        if (!canChange(viewer, source)) throw AccessDeniedException("source $id is not yours to delete")
        if (isRunning(id)) throw RunInProgressException(source.name)
        feedScheduler.cancel(id)
        transactions.executeWithoutResult {
            val rows = catalogService.rowsOf(id)
            repository.deleteSource(id)
            catalogService.recompute(rows)
        }
        deleteTree(datafill.uploadDir.resolve(id.toString()))
    }

    /**
     * Stores the upload and runs the source's plugin on it. The returned run says whether it
     * succeeded; a failed run leaves the pool as it was.
     *
     * @throws IllegalArgumentException if the file is too large or the source takes no upload
     */
    fun upload(viewer: Account, id: Long, filename: String?, contentType: String?, size: Long, input: InputStream): SourceRun {
        val source = source(viewer, id)
        if (!canChange(viewer, source)) throw AccessDeniedException("source $id is not yours to import into")
        pluginService.requireEnabled(source.pluginId)
        val plugin = plugin(source)
        require(takesUpload(plugin.descriptor)) { "source '${source.name}' does not take uploaded files" }
        require(size in 1..datafill.maxUploadSize.toBytes()) { "the file must be between 1 byte and ${datafill.maxUploadSize.toMegabytes()} MB" }
        if (!running.add(id)) throw RunInProgressException(source.name)
        try {
            val name = safeName(filename)
            val runId = repository.insertRun(id, RunTrigger.UPLOAD, viewer.id, name, Instant.now(clock))
            val upload = try {
                val path = store(id, runId, name, input)
                repository.setUploadPath(runId, datafill.uploadDir.relativize(path).toString())
                StoredUpload(path, name, contentType)
            } catch (e: Exception) {
                return fail(runId, emptyList(), e)
            }
            return execute(source, plugin, runId, upload)
        } finally {
            running.remove(id)
        }
    }

    /** Marks runs a restart interrupted as failed; called once at startup. */
    fun failInterruptedRuns(): Int = repository.failRunning("interrupted by a restart", Instant.now(clock))

    fun countSources(): Long = repository.countSources()

    /** Shared sources whose latest scheduled run failed, by name. */
    fun failedFeeds(): List<String> = repository.sharedWithFailedScheduledRun()

    /** Runs started in the last day, by status. */
    fun recentRunCounts(): Map<String, Long> = repository.statusCounts(Instant.now(clock).minus(Duration.ofDays(1)))

    fun datafill(): IngestDatafill = datafill

    private fun fail(runId: Long, warnings: List<RunWarning>, e: Exception): SourceRun {
        // A plugin's IllegalArgumentException describes bad input, and a SourceHttpException an
        // unreachable or failing service, to the user; anything else is ours.
        val message = when (e) {
            is IllegalArgumentException -> e.message ?: "the file could not be read"
            is SourceHttpException -> e.message ?: "the feed could not be fetched"
            else -> {
                log.error("source run {} failed", runId, e)
                "the import failed unexpectedly (${e.javaClass.simpleName}); see the application log"
            }
        }
        repository.finishRun(runId, RunStatus.FAILED, emptyMap(), warnings, message, Instant.now(clock))
        return repository.run(runId)
    }

    private fun parameters(plugin: SourcePlugin, source: Source) =
        when (val result = pluginService.parseParameters(plugin.descriptor.id, source.params)) {
            is ParameterResult.Valid -> result.values
            is ParameterResult.Invalid ->
                throw IllegalArgumentException("source parameters: " + result.errors.joinToString("; ") { "${it.key} ${it.message}" })
        }

    /** Copies the upload to `<uploadDir>/<source>/<run>/<name>`, refusing more than the size limit. */
    private fun store(sourceId: Long, runId: Long, name: String, input: InputStream): Path {
        val dir = Files.createDirectories(datafill.uploadDir.resolve(sourceId.toString()).resolve(runId.toString()))
        val path = dir.resolve(name)
        val limit = datafill.maxUploadSize.toBytes()
        Files.newOutputStream(path).use { out ->
            val copied = input.copyTo(out)
            require(copied in 1..limit) { "the file must be between 1 byte and ${datafill.maxUploadSize.toMegabytes()} MB" }
        }
        return path
    }

    private fun deleteTree(dir: Path) {
        if (!Files.exists(dir)) return
        Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
    }

    private companion object {
        val PRIORITIES = -100..100

        fun takesUpload(descriptor: PluginDescriptor) = descriptor.parameters.any { it.type is ParameterType.Upload }

        /** The file name without directories, in characters safe on any file system. */
        fun safeName(filename: String?): String {
            val base = filename.orEmpty().substringAfterLast('/').substringAfterLast('\\')
            return base.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.').take(100).ifEmpty { "upload" }
        }
    }
}
