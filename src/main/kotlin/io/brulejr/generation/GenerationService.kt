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

import io.brulejr.account.Account
import io.brulejr.plugin.ParameterResult
import io.brulejr.plugin.PluginService
import io.brulejr.pluginapi.StableIds
import io.brulejr.pluginapi.candidate.Candidate
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetContext
import io.brulejr.pluginapi.transform.TransformContext
import io.brulejr.pluginapi.transform.TransformPlugin
import io.brulejr.recipe.Recipe
import io.brulejr.recipe.RecipeService
import org.slf4j.LoggerFactory
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ExecutorService
import java.util.concurrent.Semaphore

/**
 * Generations of a user's recipes (PLAN.md §5.1, §5.7, ADR-0010): select from the pool, expand
 * (ADR-0013), run the transform chain, write with the target, and pack the files and the report
 * into a ZIP. A run starts at once and works on [executor]; at most
 * [GenerationDatafill.maxConcurrent] run together.
 */
class GenerationService(
    private val repository: GenerationRepository,
    private val recipeService: RecipeService,
    private val pluginService: PluginService,
    private val packager: ArtifactPackager,
    private val progress: GenerationProgress,
    private val executor: ExecutorService,
    private val datafill: GenerationDatafill,
    private val clock: Clock,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val slots = Semaphore(datafill.maxConcurrent)

    /**
     * Starts a generation of the viewer's recipe and returns its run, still queued.
     *
     * @throws GenerationRefusedException when the profile lacks a callsign or DMR ID, or the
     *   recipe's target is not loaded
     * @throws NoSuchElementException if the recipe is not the viewer's
     */
    fun start(viewer: Account, recipeId: Long): GenerationRun {
        val recipe = recipeService.recipe(viewer, recipeId)
        val callsign = viewer.callsign
        val dmrId = viewer.dmrId
        if (callsign.isNullOrBlank() || dmrId == null) {
            throw GenerationRefusedException("Set your callsign and DMR ID in your profile first: the codeplug needs them.", needsProfile = true)
        }
        try {
            recipeService.target(recipe)
        } catch (e: IllegalStateException) {
            throw GenerationRefusedException("This recipe cannot run: ${e.message}.")
        }
        val runId = repository.insert(recipe.id, viewer.id!!, recipe.name, recipe, Instant.now(clock))
        progress.started(runId)
        progress.publish(runId, ProgressEvent("queued", "Waiting for a free slot", 0))
        val settings = RadioSettings(callsign = callsign, dmrId = dmrId, introLines = listOf(callsign))
        executor.submit { execute(runId, viewer, recipe, settings) }
        return run(viewer, runId)
    }

    fun run(viewer: Account, id: Long): GenerationRun = repository.run(viewer.id!!, id) ?: throw NoSuchElementException("no generation $id")

    /** The run's progress stream; checks the run is the viewer's first. */
    fun events(viewer: Account, id: Long): SseEmitter = progress.subscribe(run(viewer, id).id)

    fun runs(viewer: Account): List<GenerationRun> = repository.runs(viewer.id!!, datafill.history)

    fun runsOf(viewer: Account, recipeId: Long, limit: Int = 10): List<GenerationRun> = repository.runsOf(viewer.id!!, recipeId, limit)

    /** The run's report, while its artifact is kept. */
    fun report(run: GenerationRun): GenerationReport? = run.artifactPath?.let { packager.readReport(Path.of(it).parent) }

    /** The run's ZIP, when it succeeded and is still kept. */
    fun artifact(viewer: Account, id: Long): Path? {
        val run = run(viewer, id)
        if (run.status != GenerationStatus.SUCCEEDED) return null
        return run.artifactPath?.let(Path::of)?.takeIf(Files::isRegularFile)
    }

    /** Removes artifacts older than the retention period and marks their runs expired. */
    fun purge(): Int {
        val expiring = repository.expiring(Instant.now(clock).minus(datafill.retention))
        expiring.forEach { run ->
            run.artifactPath?.let { deleteTree(Path.of(it).parent) }
            repository.expire(run.id)
        }
        if (expiring.isNotEmpty()) log.info("Removed the artifacts of {} expired generations", expiring.size)
        return expiring.size
    }

    fun failInterruptedRuns(): Int = repository.failUnfinished("interrupted by a restart", Instant.now(clock))

    fun recentRunCounts(): Map<String, Long> = repository.statusCounts(Instant.now(clock).minusSeconds(86_400))

    fun running(): Int = progress.running()

    fun datafill(): GenerationDatafill = datafill

    private fun execute(runId: Long, viewer: Account, recipe: Recipe, settings: RadioSettings) {
        try {
            slots.acquire()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            finishFailed(runId, "interrupted while waiting")
            return
        }
        try {
            repository.markRunning(runId)
            val path = generate(runId, viewer, recipe, settings)
            log.info("Generation {} of recipe {} wrote {}", runId, recipe.id, path.fileName)
        } catch (e: Exception) {
            log.warn("Generation {} of recipe {} failed", runId, recipe.id, e)
            repository.fail(runId, e.message ?: e.javaClass.simpleName, Instant.now(clock))
        } finally {
            slots.release()
            progress.finished(runId)
        }
    }

    private fun generate(runId: Long, viewer: Account, recipe: Recipe, settings: RadioSettings): Path {
        val startedAt = Instant.now(clock)
        val entries = mutableListOf<ReportEntry>()
        val (target, profile) = recipeService.target(recipe)

        progress.publish(runId, ProgressEvent("select", "Selecting from your pool", 10))
        val selection = recipeService.select(viewer, recipe)
        entries += selection.report

        progress.publish(runId, ProgressEvent("expand", "Making channels from ${selection.candidates.repeaters.size} repeaters", 30))
        val expansion = Expander(recipe.name, settings).expand(selection.candidates)
        entries += expansion.report

        progress.publish(runId, ProgressEvent("transform", "Running the transform chain", 50))
        val ir = transform(expansion.ir, recipe, profile, entries) { selection.candidates.candidate(it) }

        progress.publish(runId, ProgressEvent("write", "Writing the codeplug for ${target.descriptor.name}", 70))
        val files = linkedMapOf<String, ByteArrayOutputStream>()
        val context = object : TargetContext {
            override val params = ParameterValues()
            override val deviceProfile = profile
            override val report = ReportSink { entries += it }
        }
        val written = target.write(ir, emptySequence(), { name ->
            ArtifactPackager.checkFileName(name)
            ByteArrayOutputStream().also { files[name] = it }
        }, context)

        progress.publish(runId, ProgressEvent("package", "Packing the ZIP", 90))
        val finishedAt = Instant.now(clock)
        val counts = linkedMapOf(
            "repeaters" to selection.candidates.repeaters.size,
            "simplex" to selection.candidates.simplex.size,
        ) + written.counts + mapOf(
            "warnings" to entries.count { it.severity.name == "WARN" },
            "errors" to entries.count { it.severity.name == "ERROR" },
        )
        val report = GenerationReport(
            runId = runId,
            recipe = recipe.name,
            target = target.descriptor.id,
            deviceProfile = profile.id,
            startedAt = startedAt,
            finishedAt = finishedAt,
            files = files.keys.toList(),
            counts = counts,
            entries = entries.toList(),
        )
        val zipName = "${StableIds.slug(recipe.name)}-${target.descriptor.id}-${STAMP.format(finishedAt)}.zip"
        val zip = packager.pack(datafill.artifactDir.resolve(runId.toString()), zipName, files.mapValues { it.value.toByteArray() }, report)
        repository.succeed(runId, zip.toString(), counts, finishedAt)
        return zip
    }

    private fun transform(
        input: CodeplugIR,
        recipe: Recipe,
        profile: DeviceProfile,
        entries: MutableList<ReportEntry>,
        candidate: (String) -> Candidate?,
    ): CodeplugIR = recipe.spec.transforms.fold(input) { ir, step ->
        val plugin = pluginService.transforms().firstOrNull { it.descriptor.id == step.pluginId }
            ?: throw IllegalStateException("the transform ${step.pluginId} is not loaded")
        val params = when (val parsed = pluginService.parseParameters(step.pluginId, step.params)) {
            is ParameterResult.Valid -> parsed.values
            is ParameterResult.Invalid ->
                throw IllegalStateException("the transform ${step.pluginId} has bad settings: ${parsed.errors.joinToString { "${it.key} ${it.message}" }}")
        }
        apply(plugin, ir, params, profile, entries, candidate)
    }

    private fun apply(
        plugin: TransformPlugin,
        ir: CodeplugIR,
        params: ParameterValues,
        profile: DeviceProfile,
        entries: MutableList<ReportEntry>,
        candidate: (String) -> Candidate?,
    ): CodeplugIR = plugin.apply(
        ir,
        params,
        object : TransformContext {
            override val deviceProfile = profile
            override val report = ReportSink { entries += it }
            override fun candidate(id: String) = candidate(id)
        },
    )

    private fun finishFailed(runId: Long, error: String) {
        repository.fail(runId, error, Instant.now(clock))
        progress.finished(runId)
    }

    private fun deleteTree(dir: Path) {
        if (!Files.exists(dir)) return
        Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
    }

    private companion object {
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(ZoneOffset.UTC)
    }
}
