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
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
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

/**
 * Sources and their runs (PLAN.md §5.3, ADR-0019). A user sees shared sources and their own;
 * changes a source only if it is theirs, or shared and they are an admin. An upload runs at
 * once, in the request: the plugin reads the stored file, and the catalog merges the result
 * as a complete snapshot of the source (ADR-0012).
 */
class IngestService(
    private val repository: IngestRepository,
    private val catalogService: CatalogService,
    private val pluginService: PluginService,
    private val datafill: IngestDatafill,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(IngestService::class.java)

    fun sources(viewer: Account): List<SourceListing> {
        val sources = repository.visibleSources(viewer.id!!)
        val lastRuns = repository.lastRuns(sources.map { it.id })
        return sources.map { SourceListing(it, pluginName(it), lastRuns[it.id]) }
    }

    /** @throws NoSuchElementException if the viewer cannot see it */
    fun source(viewer: Account, id: Long): Source =
        repository.visibleSource(viewer.id!!, id) ?: throw NoSuchElementException("no source $id")

    /** The display name of a source's plugin, or its id when the plugin is not loaded. */
    fun pluginName(source: Source): String = pluginService.descriptor(source.pluginId)?.name ?: source.pluginId

    fun runs(viewer: Account, id: Long): List<SourceRun> = repository.runs(source(viewer, id).id, datafill.runHistory)

    fun canChange(viewer: Account, source: Source): Boolean = source.ownerId == viewer.id || (source.shared && viewer.admin)

    /** Source plugins a user can create sources for in M1: stored ones that take an uploaded file. */
    fun uploadPlugins(): List<PluginDescriptor> =
        pluginService.sources().filter { it.storagePolicy == StoragePolicy.PERSIST && takesUpload(it.descriptor) }.map { it.descriptor }

    /** Creates a private source for the viewer (shared ones arrive with the feeds, M3). */
    fun create(viewer: Account, form: SourceForm): SourceCreation {
        val name = form.name?.trim().orEmpty()
        val errors = linkedMapOf<String, String>()
        when {
            name.isEmpty() -> errors["name"] = "is required"
            name.length > 100 -> errors["name"] = "must be at most 100 characters"
            repository.nameTaken(viewer.id, name) -> errors["name"] = "is already used by another of your sources"
        }
        val pluginKnown = uploadPlugins().any { it.id == form.pluginId }
        if (!pluginKnown) errors["pluginId"] = "is not a source you can upload to"
        val priority = form.priority ?: 0
        if (priority !in PRIORITIES) errors["priority"] = "must be from ${PRIORITIES.first} to ${PRIORITIES.last}"
        val params = settings(form.params)
        if (pluginKnown) errors += parameterErrors(form.pluginId!!, params)
        if (errors.isNotEmpty()) return SourceCreation(null, errors)
        val id = repository.insertSource(form.pluginId!!, name, viewer.id, priority, params, Instant.now(clock))
        return SourceCreation(source(viewer, id), emptyMap())
    }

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
        val plugin = pluginService.sources().firstOrNull { it.descriptor.id == source.pluginId }
            ?: throw IllegalStateException("the plugin '${source.pluginId}' of source $id is not loaded")
        require(takesUpload(plugin.descriptor)) { "source '${source.name}' does not take uploaded files" }
        require(size in 1..datafill.maxUploadSize.toBytes()) { "the file must be between 1 byte and ${datafill.maxUploadSize.toMegabytes()} MB" }

        val name = safeName(filename)
        val runId = repository.insertRun(id, RunTrigger.UPLOAD, viewer.id, name, Instant.now(clock))
        val context = try {
            val path = store(id, runId, name, input)
            repository.setUploadPath(runId, datafill.uploadDir.relativize(path).toString())
            RunContext(parameters(plugin, source), StoredUpload(path, name, contentType), repository.lastSuccess(id), datafill.maxWarnings)
        } catch (e: Exception) {
            return fail(runId, emptyList(), e)
        }
        try {
            val batch = plugin.fetch(context)
            val result = transactions.execute {
                catalogService.merge(batch, BatchOrigin(id, source.ownerId, runId, snapshot = true))
            }!!
            val warnings = context.warnings() + result.warnings.map { RunWarning(message = it) }
            repository.finishRun(runId, RunStatus.SUCCEEDED, result.counts, warnings, null, Instant.now(clock))
        } catch (e: Exception) {
            return fail(runId, context.warnings(), e)
        }
        return repository.run(runId)
    }

    /** Marks runs a restart interrupted as failed; called once at startup. */
    fun failInterruptedRuns(): Int = repository.failRunning("interrupted by a restart", Instant.now(clock))

    fun countSources(): Long = repository.countSources()

    /** Runs started in the last day, by status. */
    fun recentRunCounts(): Map<String, Long> = repository.statusCounts(Instant.now(clock).minus(Duration.ofDays(1)))

    fun datafill(): IngestDatafill = datafill

    private fun fail(runId: Long, warnings: List<RunWarning>, e: Exception): SourceRun {
        // A plugin's IllegalArgumentException describes a bad file to the user; anything else is ours.
        val message = if (e is IllegalArgumentException) e.message ?: "the file could not be read" else {
            log.error("source run {} failed", runId, e)
            "the import failed unexpectedly (${e.javaClass.simpleName}); see the application log"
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
