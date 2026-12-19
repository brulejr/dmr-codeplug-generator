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
import io.brulejr.contacts.ContactsService
import io.brulejr.pluginapi.StableIds
import io.brulejr.pluginapi.candidate.CandidateSet
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportSink
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.ArtifactSink
import io.brulejr.pluginapi.target.DeviceLimits
import io.brulejr.pluginapi.target.DeviceProfile
import io.brulejr.pluginapi.target.TargetContext
import io.brulejr.pluginapi.target.TargetPlugin
import io.brulejr.pluginapi.target.WriteReport
import io.brulejr.recipe.Recipe
import io.brulejr.recipe.RecipeContacts
import io.brulejr.recipe.RecipeService
import io.brulejr.recipe.RecipeTarget
import io.brulejr.recipe.TargetChoice
import org.slf4j.LoggerFactory
import org.springframework.scheduling.support.CronExpression
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ExecutorService
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicReference

/**
 * Generations of a user's recipes (PLAN.md §5.1, §5.7, ADR-0010): select from the pool, expand
 * (ADR-0013), run the transform chain, write with the target, and pack the files and the report
 * into a ZIP. A run starts at once and works on [executor]; at most
 * [GenerationDatafill.maxConcurrent] run together.
 */
class GenerationService(
    private val repository: GenerationRepository,
    private val recipeService: RecipeService,
    private val builder: CodeplugBuilder,
    private val contactsService: ContactsService,
    private val packager: ArtifactPackager,
    private val progress: GenerationProgress,
    private val executor: ExecutorService,
    private val datafill: GenerationDatafill,
    private val clock: Clock,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val slots = Semaphore(datafill.maxConcurrent)
    private val lastPurge = AtomicReference<PurgeOutcome?>()

    /**
     * Starts one generation of the viewer's recipe per target, side by side (ADR-0028), or of
     * [target] alone, and returns the runs, still queued, in the recipe's target order.
     *
     * @param target one of the recipe's targets, `plugin/profile`; null for all of them
     * @throws GenerationRefusedException when the profile lacks a callsign or DMR ID, [target] is
     *   not one of the recipe's, or a target to run is not loaded
     * @throws NoSuchElementException if the recipe is not the viewer's
     */
    fun start(viewer: Account, recipeId: Long, target: String? = null): List<GenerationRun> {
        val recipe = recipeService.recipe(viewer, recipeId)
        val callsign = viewer.callsign
        val dmrId = viewer.dmrId
        if (callsign.isNullOrBlank() || dmrId == null) {
            throw GenerationRefusedException("Set your callsign and DMR ID in your profile first: the codeplug needs them.", needsProfile = true)
        }
        val targets = if (target == null) recipe.targets else recipe.targets.filter { it.value == target }
        if (targets.isEmpty()) throw GenerationRefusedException("The recipe has no target ${target ?: ""}.".replace(" .", "."))
        targets.forEach {
            val off = recipeService.switchedOff(recipe, it)
            if (off.isNotEmpty()) {
                throw GenerationRefusedException("This recipe cannot run: ${off.joinToString(" and ")} ${if (off.size == 1) "is" else "are"} switched off by an admin.")
            }
            try {
                recipeService.resolve(it)
            } catch (e: IllegalStateException) {
                throw GenerationRefusedException("This recipe cannot run: ${e.message}. Remove that target or load its plugin.")
            }
            try {
                recipeService.targetInput(recipe, it)
            } catch (e: IllegalStateException) {
                throw GenerationRefusedException("This recipe cannot run yet: ${e.message}.")
            }
        }
        val settings = RadioSettings(callsign = callsign, dmrId = dmrId, introLines = listOf(callsign))
        return targets.map { recipeTarget ->
            val runId = repository.insert(recipe.id, viewer.id!!, recipe.name, recipeTarget, recipe, Instant.now(clock))
            progress.started(runId)
            progress.publish(runId, ProgressEvent("queued", "Waiting for a free slot", 0))
            executor.submit { execute(runId, viewer, recipe, recipeTarget, settings) }
            run(viewer, runId)
        }
    }

    /**
     * The views of the viewer's recipe the preview offers (ADR-0044): raw, common, then one per
     * target of the recipe, in its order.
     *
     * @throws NoSuchElementException if the viewer can neither own nor read the recipe
     */
    fun previewViews(viewer: Account, recipeId: Long): List<PreviewView> {
        val recipe = recipeService.readable(viewer, recipeId)
        val edited = recipeService.editedCodeplugLayers(recipe)
        return listOf(
            PreviewView(PreviewView.RAW, "Raw: as expanded, before the transforms"),
            PreviewView(PreviewView.COMMON, "Common: after the transforms, for no radio", PreviewView.COMMON in edited),
        ) + recipeService.targetPreviews(recipe).map { PreviewView(it.value, "Radio: ${it.label}", it.value in edited) }
    }

    /**
     * The viewer's recipe as a codeplug, from the pool as it is now, in one of its [previewViews]
     * (ADR-0032, ADR-0044):
     * - `raw`: selected and expanded, before the transform chain;
     * - `common`: run through its transform chain with no device limits;
     * - a target of the recipe, `plugin/profile`: run through the chain with that radio's profile,
     *   fitted to it with its radio layer of edits (ADR-0045), and prepared as its target writes it.
     *
     * A recipe shared with the viewer is built the same way, from the viewer's own pool (ADR-0039).
     *
     * @throws GenerationRefusedException when a transform of the chain, or the view's target, is not
     *   loaded or has bad settings
     * @throws NoSuchElementException if the viewer can neither own nor read the recipe, or it has no
     *   such view
     */
    fun preview(viewer: Account, recipeId: Long, view: String = PreviewView.COMMON): CodeplugPreview {
        val recipe = recipeService.readable(viewer, recipeId)
        val target = when (view) {
            PreviewView.RAW, PreviewView.COMMON -> null
            else -> recipe.targets.firstOrNull { it.value == view } ?: throw NoSuchElementException("the recipe has no view $view")
        }
        var settings = ResolvedSettings.NONE
        val (ir, built, entries) = try {
            if (target == null) {
                val built = builder.build(viewer, recipe, CodeplugBuilder.PREVIEW_SETTINGS, CodeplugBuilder.NO_RADIO)
                if (view == PreviewView.RAW) Triple(built.expanded, built, built.expandedEntries) else Triple(built.ir, built, built.entries)
            } else {
                val (plugin, profile) = recipeService.resolve(target)
                val built = builder.build(viewer, recipe, CodeplugBuilder.PREVIEW_SETTINGS, profile, target.value)
                val fitted = builder.fit(built, recipe, target, profile)
                settings = fitted.settings
                val entries = (built.entries + fitted.entries).toMutableList()
                val prepared = plugin.prepare(
                    fitted.ir,
                    object : TargetContext {
                        override val params = ParameterValues()
                        override val deviceProfile = profile
                        override val report = ReportSink { entries += it }
                    },
                )
                Triple(prepared, built, entries.toList())
            }
        } catch (e: IllegalStateException) {
            throw GenerationRefusedException("The codeplug cannot be built: ${e.message}.")
        }
        val channels = PreviewChannel.of(ir, settings)
        return CodeplugPreview(
            view = view,
            counts = linkedMapOf(
                "repeaters" to built.selection.candidates.repeaters.size,
                "simplex" to built.selection.candidates.simplex.size,
                "channels" to channels.size,
                "dmrChannels" to channels.count { it.mode == "DMR" },
                "fmChannels" to channels.count { it.mode == "FM" },
                "zones" to ir.zones.size,
                "scanLists" to ir.scanLists.size,
                "rxGroupLists" to ir.rxGroupLists.size,
                "talkgroups" to ir.talkgroups.size,
                "warnings" to entries.count { it.severity == Severity.WARN },
                "errors" to entries.count { it.severity == Severity.ERROR },
            ),
            channels = channels,
            zones = ir.zones,
            scanLists = ir.scanLists,
            rxGroupLists = ir.rxGroupLists,
            talkgroups = ir.talkgroups,
            entries = entries,
            contacts = previewContacts(recipe),
        )
    }

    /** The recipe's contacts counted in the cached list, never downloading it; null with contacts off. */
    private fun previewContacts(recipe: Recipe): PreviewContacts? {
        val contacts = recipe.spec.contacts
        if (!contacts.enabled) return null
        val count = try {
            contactsService.count(contacts.pluginId, contacts.countries.toSet(), contacts.regions.toSet())
        } catch (e: NoSuchElementException) {
            return PreviewContacts(contacts.countries, contacts.regions, false, null, null, emptyList())
        }
        val matching = count?.matching
        return PreviewContacts(
            countries = contacts.countries,
            regions = contacts.regions,
            sourceLoaded = true,
            matching = matching,
            downloadedAt = count?.downloadedAt,
            targets = recipeService.targetPreviews(recipe).map { target ->
                val cap = target.contactCap
                PreviewContactTarget(
                    label = target.label,
                    cap = cap,
                    cappedByDevice = target.contactsCappedByDevice,
                    contacts = matching?.let { if (cap == null) it else minOf(it, cap) },
                )
            },
        )
    }

    fun run(viewer: Account, id: Long): GenerationRun = repository.run(viewer.id!!, id) ?: throw NoSuchElementException("no generation $id")

    /** The run's progress stream; checks the run is the viewer's first. */
    fun events(viewer: Account, id: Long): SseEmitter = progress.subscribe(run(viewer, id).id)

    fun runs(viewer: Account): List<GenerationRun> = repository.runs(viewer.id!!, datafill.history)

    fun runsOf(viewer: Account, recipeId: Long, limit: Int = 10): List<GenerationRun> = repository.runsOf(viewer.id!!, recipeId, limit)

    /** The run's report, while its artifact is kept, or a refused run's report (ADR-0052, decision 9). */
    fun report(run: GenerationRun): GenerationReport? =
        run.artifactPath?.let { packager.readReport(Path.of(it).parent) }
            ?: if (run.status == GenerationStatus.FAILED) packager.readReport(datafill.artifactDir.resolve(run.id.toString())) else null

    /**
     * The codeplug the viewer's run [id] wrote (ADR-0046), in the preview's shape, with the run's
     * report entries and counts.
     *
     * @throws NoSuchElementException if the run is not the viewer's, or kept no codeplug
     */
    fun runCodeplug(viewer: Account, id: Long): CodeplugPreview {
        val run = run(viewer, id)
        val dir = run.artifactPath?.let { Path.of(it).parent } ?: throw NoSuchElementException("generation $id kept no codeplug")
        val codeplug = packager.readCodeplug(dir) ?: throw NoSuchElementException("generation $id kept no codeplug")
        val entries = packager.readReport(dir)?.entries.orEmpty()
        return CodeplugPreview(
            view = "${run.targetPluginId}/${run.deviceProfileId}",
            counts = linkedMapOf(
                "repeaters" to (run.counts["repeaters"] ?: 0),
                "simplex" to (run.counts["simplex"] ?: 0),
                "channels" to codeplug.channels.size,
                "dmrChannels" to codeplug.channels.count { it.mode == "DMR" },
                "fmChannels" to codeplug.channels.count { it.mode == "FM" },
                "zones" to codeplug.zones.size,
                "scanLists" to codeplug.scanLists.size,
                "rxGroupLists" to codeplug.rxGroupLists.size,
                "talkgroups" to codeplug.talkgroups.size,
                "warnings" to entries.count { it.severity == Severity.WARN },
                "errors" to entries.count { it.severity == Severity.ERROR },
            ),
            channels = codeplug.channels,
            zones = codeplug.zones,
            scanLists = codeplug.scanLists,
            rxGroupLists = codeplug.rxGroupLists,
            talkgroups = codeplug.talkgroups,
            entries = entries,
        )
    }

    /** The run's ZIP, when it succeeded and is still kept. */
    fun artifact(viewer: Account, id: Long): Path? {
        val run = run(viewer, id)
        if (run.status != GenerationStatus.SUCCEEDED) return null
        return run.artifactPath?.let(Path::of)?.takeIf(Files::isRegularFile)
    }

    /**
     * Deletes one of the viewer's finished generations and its files (ADR-0028).
     *
     * @throws NoSuchElementException if it is not theirs
     * @throws GenerationBusyException while it is queued or running
     */
    fun delete(viewer: Account, id: Long) {
        val run = run(viewer, id)
        if (run.status == GenerationStatus.QUEUED || run.status == GenerationStatus.RUNNING) throw GenerationBusyException(id)
        repository.delete(viewer.id!!, id)
        deleteTree(datafill.artifactDir.resolve(id.toString()))
    }

    /** Removes artifacts older than the retention period and marks their runs expired. */
    fun purge(): Int {
        val expiring = repository.expiring(Instant.now(clock).minus(datafill.retention))
        expiring.forEach { run ->
            run.artifactPath?.let { deleteTree(Path.of(it).parent) }
            repository.expire(run.id)
        }
        if (expiring.isNotEmpty()) log.info("Removed the artifacts of {} expired generations", expiring.size)
        // Refused runs keep only their report, for as long as a ZIP is kept.
        repository.failedBefore(Instant.now(clock).minus(datafill.retention)).forEach { deleteTree(datafill.artifactDir.resolve(it.toString())) }
        lastPurge.set(PurgeOutcome(Instant.now(clock), expiring.size))
        return expiring.size
    }

    /** The last purge since the application started, or null when none has run yet. */
    fun lastPurge(): PurgeOutcome? = lastPurge.get()

    /** When the daily purge runs next. */
    fun nextPurge(): Instant =
        CronExpression.parse(GenerationPurge.CRON).next(ZonedDateTime.now(clock.withZone(ZoneId.systemDefault())))!!.toInstant()

    /** The ZIPs on the artifacts volume and their total size. */
    fun artifactUsage(): ArtifactUsage {
        val dir = datafill.artifactDir
        if (!Files.isDirectory(dir)) return ArtifactUsage(0, 0)
        return Files.walk(dir).use { paths ->
            val zips = paths.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".zip") }.toList()
            ArtifactUsage(zips.size, zips.sumOf { Files.size(it) })
        }
    }

    fun failInterruptedRuns(): Int = repository.failUnfinished("interrupted by a restart", Instant.now(clock))

    fun recentRunCounts(): Map<String, Long> = repository.statusCounts(Instant.now(clock).minusSeconds(86_400))

    fun running(): Int = progress.running()

    fun datafill(): GenerationDatafill = datafill

    /** The loaded targets by `plugin/profile`, for showing each run's radio. */
    fun targets(): Map<String, TargetChoice> = recipeService.targets().associateBy { it.value }

    private fun execute(runId: Long, viewer: Account, recipe: Recipe, recipeTarget: RecipeTarget, settings: RadioSettings) {
        try {
            slots.acquire()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            finishFailed(runId, "interrupted while waiting")
            return
        }
        try {
            repository.markRunning(runId)
            val path = generate(runId, viewer, recipe, recipeTarget, settings)
            log.info("Generation {} of recipe {} wrote {}", runId, recipe.id, path.fileName)
        } catch (e: RunRefusedException) {
            log.info("Generation {} of recipe {} refused: {}", runId, recipe.id, e.message)
            repository.fail(runId, e.message!!, Instant.now(clock), e.counts)
        } catch (e: Exception) {
            log.warn("Generation {} of recipe {} failed", runId, recipe.id, e)
            runCatching { deleteTree(datafill.artifactDir.resolve(runId.toString())) }
            repository.fail(runId, e.message ?: e.javaClass.simpleName, Instant.now(clock))
        } finally {
            slots.release()
            progress.finished(runId)
        }
    }

    private fun generate(runId: Long, viewer: Account, recipe: Recipe, recipeTarget: RecipeTarget, settings: RadioSettings): Path {
        val startedAt = Instant.now(clock)
        val entries = mutableListOf<ReportEntry>()
        val (target, profile) = recipeService.resolve(recipeTarget)

        val built = builder.build(viewer, recipe, settings, profile, recipeTarget.value) { step, repeaters ->
            when (step) {
                "select" -> progress.publish(runId, ProgressEvent("select", "Selecting from your pool", 10))
                "expand" -> progress.publish(runId, ProgressEvent("expand", "Making channels from $repeaters repeaters", 30))
                "transform" -> progress.publish(runId, ProgressEvent("transform", "Running the transform chain", 50))
            }
        }
        val selection = built.selection
        entries += built.entries

        progress.publish(runId, ProgressEvent("fit", "Fitting to ${profile.name}", 60))
        val fitted = builder.fit(built, recipe, recipeTarget, profile)
        entries += fitted.entries
        val ir = fitted.ir
        refuseOnErrors(runId, recipe, target, profile, startedAt, selection.candidates, ir, entries)

        progress.publish(runId, ProgressEvent("write", "Writing the codeplug for ${target.descriptor.name}", 70))
        val runDir = datafill.artifactDir.resolve(runId.toString())
        val staging = runDir.resolve(STAGING)
        val files = linkedMapOf<String, Path>()
        val sink = ArtifactSink { name ->
            ArtifactPackager.checkFileName(name)
            val file = staging.resolve(name)
            Files.createDirectories(file.parent)
            files[name] = file
            Files.newOutputStream(file)
        }
        val input = recipeService.targetInput(recipe, recipeTarget)
        val context = object : TargetContext {
            override val params = input.params
            override val deviceProfile = profile
            override val report = ReportSink { entries += it }
            override fun file(key: String) = input.files[key]
            override fun channelSettings(channelId: String) = fitted.settings.of(channelId)
        }
        val contacts = recipe.spec.contacts
        val written = if (contacts.enabled) {
            progress.publish(runId, ProgressEvent("write", "Writing the codeplug and streaming contacts", 70))
            writeWithContacts(target, ir, sink, context, contacts, profile, entries)
        } else {
            target.write(ir, emptySequence(), sink, context)
        }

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
        val zipName = "${StableIds.slug(recipe.name)}-${target.descriptor.id}-${StableIds.slug(profile.id)}-${STAMP.format(finishedAt)}.zip"
        val zip = packager.pack(runDir, zipName, files, report)
        // What went to the radio, as its target prepared it, kept for the run's page (ADR-0046).
        val prepared = target.prepare(
            ir,
            object : TargetContext {
                override val params = input.params
                override val deviceProfile = profile
                override val report = ReportSink { }
                override fun file(key: String) = input.files[key]
            },
        )
        packager.writeCodeplug(runDir, RunCodeplug.of(prepared, fitted.settings))
        deleteTree(staging)
        repository.succeed(runId, zip.toString(), counts, finishedAt)
        return zip
    }

    /**
     * Streams the recipe's contacts from the contact cache into the target, cut at the smaller
     * of the recipe's limit and the radio's (ADR-0025). Nothing is kept in memory or the database.
     */
    private fun writeWithContacts(
        target: TargetPlugin,
        ir: CodeplugIR,
        sink: ArtifactSink,
        context: TargetContext,
        contacts: RecipeContacts,
        profile: DeviceProfile,
        entries: MutableList<ReportEntry>,
    ): WriteReport {
        val deviceMax = profile.limits.maxContacts
        val cap = contacts.cap(deviceMax)
        var passed = 0
        var cut = false
        val result = contactsService.stream(contacts.pluginId, contacts.filter(deviceMax), { entries += it }) { stream ->
            val limited = stream.takeWhile { _ ->
                if (cap == null || passed < cap) {
                    passed++
                    true
                } else {
                    cut = true
                    false
                }
            }
            target.write(ir, limited, sink, context)
        }
        if (cut && contacts.cappedByDevice(deviceMax)) {
            entries += ReportEntry(
                Severity.WARN, ReportStage.WRITE, "CONTACTS_CAPPED", "$passed contacts",
                "more contacts match than ${profile.name} holds; the ${"%,d".format(passed)} lowest DMR IDs were kept",
            )
        }
        if (passed == 0) {
            entries += ReportEntry(
                Severity.WARN, ReportStage.SELECT, "CONTACTS_NONE", contacts.pluginId,
                "no contact matches the recipe's countries and regions",
            )
        }
        return result
    }

    private fun finishFailed(runId: Long, error: String) {
        repository.fail(runId, error, Instant.now(clock))
        progress.finished(runId)
    }

    /**
     * Refuses the run when its report, with what the target's `prepare` adds, has an error (ADR-0052, decision 9):
     * keeps the report in the run's folder, writes nothing else, and throws [RunRefusedException].
     */
    private fun refuseOnErrors(
        runId: Long,
        recipe: Recipe,
        target: TargetPlugin,
        profile: DeviceProfile,
        startedAt: Instant,
        candidates: CandidateSet,
        ir: CodeplugIR,
        entries: List<ReportEntry>,
    ) {
        val checked = entries.toMutableList()
        target.prepare(
            ir,
            object : TargetContext {
                override val params = ParameterValues()
                override val deviceProfile = profile
                override val report = ReportSink { checked += it }
            },
        )
        val errors = checked.filter { it.severity == Severity.ERROR }
        if (errors.isEmpty()) return
        val counts = linkedMapOf(
            "repeaters" to candidates.repeaters.size,
            "simplex" to candidates.simplex.size,
            "warnings" to checked.count { it.severity == Severity.WARN },
            "errors" to errors.size,
        )
        val report = GenerationReport(
            runId = runId, recipe = recipe.name, target = target.descriptor.id, deviceProfile = profile.id,
            startedAt = startedAt, finishedAt = Instant.now(clock), files = emptyList(), counts = counts, entries = checked,
        )
        packager.writeReport(datafill.artifactDir.resolve(runId.toString()), report)
        val first = errors.take(REFUSAL_SHOWN).joinToString(", ") { "${it.code} \"${it.subject}\"" } + if (errors.size > REFUSAL_SHOWN) ", ..." else ""
        val noun = if (errors.size == 1) "error" else "errors"
        throw RunRefusedException("Refused: ${errors.size} $noun in the report ($first). Nothing was written; fix them and generate again.", counts)
    }

    private fun deleteTree(dir: Path) {
        if (!Files.exists(dir)) return
        Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
    }

    private companion object {
        const val STAGING = "staging"

        /** How many errors a refused run's message names. */
        const val REFUSAL_SHOWN = 3

        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(ZoneOffset.UTC)
    }
}
