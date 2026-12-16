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

package io.brulejr.catalog

import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.StableIds
import io.brulejr.pluginapi.candidate.CandidateRepeater
import io.brulejr.pluginapi.candidate.CandidateSet
import io.brulejr.pluginapi.candidate.CandidateSimplex
import io.brulejr.pluginapi.candidate.CandidateTalkgroup
import io.brulejr.pluginapi.candidate.TalkgroupPlanEntry
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.report.ReportStage
import io.brulejr.pluginapi.report.Severity
import java.time.Clock
import java.time.Instant

/**
 * The pool (PLAN.md §6.2, ADR-0008, ADR-0012, ADR-0019): merges each source's batch into
 * shared or private rows, keeps every source's own values, and answers queries scoped to the
 * viewer. The write methods expect the caller's transaction.
 */
class CatalogService(
    private val repository: CatalogRepository,
    private val edits: PoolEditRepository,
    private val datafill: CatalogDatafill,
    private val clock: Clock,
) {

    /** Merges one run's batch into the pool. */
    fun merge(raw: SourceBatch, origin: BatchOrigin): MergeResult {
        val batch = BatchNormalizer.normalize(raw)
        val now = Instant.now(clock)
        repository.lockMerges()
        val warnings = mutableListOf<String>()

        // Repeaters: this source's record if it has one, else a matching repeater, else a new one.
        // Known records go first, so a new record cannot take a repeater one of them claims.
        val repeaterKeys = repository.repeaterKeys(origin.sourceId)
        var repeatersNew = 0
        val repeaterIds = batch.repeaters.sortedBy { it.nativeKey !in repeaterKeys }.associate { r ->
            val fields = RepeaterFields.of(r)
            val id = repeaterKeys[r.nativeKey] ?: (matchRepeater(origin, fields) ?: repository.insertRepeater(origin.ownerId, fields, now))
            if (r.nativeKey !in repeaterKeys) repeatersNew++
            repository.upsertRepeaterProvenance(origin, r.nativeKey, id, fields, now)
            r.nativeKey to id
        }

        val simplexKeys = repository.simplexKeys(origin.sourceId)
        var simplexNew = 0
        val simplexIds = batch.simplex.sortedBy { it.nativeKey !in simplexKeys }.map { s ->
            val fields = SimplexFields.of(s)
            val id = simplexKeys[s.nativeKey] ?: (repository.simplexMatch(origin, fields) ?: repository.insertSimplex(origin.ownerId, fields, now))
            if (s.nativeKey !in simplexKeys) simplexNew++
            repository.upsertSimplexProvenance(origin, s.nativeKey, id, fields, now)
            id
        }.toSet()

        // Records this run lacks, before the plans: a retired record's plan goes with it.
        val retired = repository.retireMissing(origin, datafill.retireAfterRuns, now)
        repository.deletePlans(origin.sourceId, retired.repeaterIds)

        // Talkgroups, then this source's plan for every repeater it reported (empty plans included).
        val named = batch.talkgroups.associateBy { it.network.lowercase() to it.number }
        val talkgroupIds = mutableMapOf<Pair<String, Int>, Long>()
        fun talkgroupId(network: String, number: Int) = talkgroupIds.getOrPut(network.lowercase() to number) {
            val tg = named[network.lowercase() to number]
            repository.upsertTalkgroup(origin.ownerId, tg?.network ?: network, number, tg?.name, tg?.category)
        }
        batch.talkgroups.forEach { talkgroupId(it.network, it.number) }
        val plans = batch.assignments.groupBy { it.repeaterNativeKey }
        repeaterIds.forEach { (key, repeaterId) ->
            val entries = plans[key].orEmpty().map { a ->
                Triple(talkgroupId(a.network, a.talkgroupNumber), a.timeslot.ordinal + 1, a.kind.name)
            }
            repository.replacePlan(origin, repeaterId, entries)
        }

        (repeaterIds.values.toSet() + retired.repeaterIds).forEach { id ->
            val conflicts = recomputeRepeater(id, now)
            if (id in repeaterIds.values) {
                val label = repository.repeaterProvenance(id).firstOrNull()?.fields?.let { "${it.label()} ${formatMhz(it.rxHz)}" }
                conflicts.forEach { warnings += "$label: ${it.describe()}" }
            }
        }
        (simplexIds + retired.simplexIds).forEach { recomputeSimplex(it, now) }

        val counts = linkedMapOf(
            "repeaters" to batch.repeaters.size,
            "repeatersNew" to repeatersNew,
            "repeatersRetired" to retired.repeaterIds.size,
            "simplex" to batch.simplex.size,
            "simplexNew" to simplexNew,
            "simplexRetired" to retired.simplexIds.size,
            "talkgroups" to talkgroupIds.size,
            "assignments" to batch.assignments.size,
        )
        return MergeResult(counts, warnings.distinct())
    }

    /** The pool rows a source has records of; recompute them with [recompute] once the source is gone. */
    fun rowsOf(sourceId: Long): PoolRows {
        repository.lockMerges()
        return repository.rowsOf(sourceId)
    }

    /** Re-merges rows from the records left; a row with none left is deleted (ADR-0012). */
    fun recompute(rows: PoolRows) {
        val now = Instant.now(clock)
        rows.repeaterIds.forEach { recomputeRepeater(it, now) }
        rows.simplexIds.forEach { recomputeSimplex(it, now) }
    }

    fun repeaters(viewerId: Long, filter: PoolFilter): PoolPage<RepeaterSummary> =
        repository.repeaters(viewerId, filter.normalized(), datafill.pageSize)

    fun simplex(viewerId: Long, filter: PoolFilter): PoolPage<SimplexSummary> =
        repository.simplex(viewerId, filter.normalized(), datafill.pageSize)

    /**
     * A repeater the viewer may see, with their edits laid over it (ADR-0022), its records,
     * plans and conflicts; null otherwise.
     */
    fun repeater(viewerId: Long, id: Long): RepeaterDetail? {
        val row = repository.repeater(viewerId, id) ?: return null
        val provenance = repository.repeaterProvenance(id, viewerId)
        val edit = edits.repeaterEdit(viewerId, id) ?: PoolEdit()
        val plans = repository.plans(id, viewerId)
        return row.copy(
            fields = row.merged.withEdits(edit.fields),
            edits = edit.fields,
            hidden = edit.hidden,
            planEdited = edit.planEdited,
            provenance = provenance,
            plans = plans,
            plan = if (edit.planEdited) edits.plan(viewerId, id) else sourcePlan(plans),
            conflicts = conflicts(provenance, RepeaterFields.COMPARED),
        )
    }

    /** A simplex channel the viewer may see, with their edits laid over it; null otherwise. */
    fun simplexChannel(viewerId: Long, id: Long): SimplexDetail? {
        val row = repository.simplexChannel(viewerId, id) ?: return null
        val provenance = repository.simplexProvenance(id, viewerId)
        val edit = edits.simplexEdit(viewerId, id) ?: PoolEdit()
        return row.copy(
            fields = row.merged.withEdits(edit.fields),
            edits = edit.fields,
            hidden = edit.hidden,
            provenance = provenance,
            conflicts = conflicts(provenance, SimplexFields.COMPARED),
        )
    }

    /**
     * The candidates [query] selects from the viewer's pool, with their edits and the plan in
     * use (ADR-0011, ADR-0024). A DMR record without a color code cannot become a channel: it
     * is left out (a mixed repeater keeps its FM side) with a report entry.
     */
    fun candidates(viewerId: Long, query: CandidateQuery): CandidateSelection {
        val report = mutableListOf<ReportEntry>()
        val talkgroups = linkedMapOf<String, CandidateTalkgroup>()
        val dmrWanted = query.modes.isEmpty() || "DMR" in query.modes
        val fmWanted = query.modes.isEmpty() || "FM" in query.modes
        val networks = query.networks.map { it.lowercase() }.toSet()
        val rows = repository.repeaterCandidates(viewerId, query)
        // Every plan in two reads, not one per repeater.
        val sourcePlans = repository.plans(rows.filterNot { it.planEdited }.map { it.id }, viewerId)
        val editedPlans = edits.plans(viewerId, rows.filter { it.planEdited }.map { it.id })
        val repeaters = rows.mapNotNull { row ->
            var mode = RepeaterMode.valueOf(row.mode)
            // The mode filter narrows a mixed repeater to the mode wanted; the network filter applies to DMR.
            mode = when {
                mode == RepeaterMode.MIXED && !fmWanted -> RepeaterMode.DMR
                mode == RepeaterMode.MIXED && !dmrWanted -> RepeaterMode.FM
                else -> mode
            }
            if ((mode == RepeaterMode.DMR && !dmrWanted) || (mode == RepeaterMode.FM && !fmWanted)) return@mapNotNull null
            if (networks.isNotEmpty() && mode != RepeaterMode.FM && row.network?.lowercase() !in networks) {
                if (mode == RepeaterMode.DMR || !fmWanted) return@mapNotNull null
                mode = RepeaterMode.FM
            }
            val subject = listOfNotNull(row.name, row.callsign).joinToString(" ")
            if (mode != RepeaterMode.FM && row.colorCode == null) {
                if (mode == RepeaterMode.DMR) {
                    report += selectEntry("MISSING_COLOR_CODE", subject, "a DMR repeater without a color code is left out")
                    return@mapNotNull null
                }
                report += selectEntry("MISSING_COLOR_CODE", subject, "no color code: only the FM channel is made")
                mode = RepeaterMode.FM
            }
            val plan = when {
                mode == RepeaterMode.FM -> emptyList()
                row.planEdited -> editedPlans[row.id].orEmpty()
                else -> sourcePlan(sourcePlans[row.id].orEmpty())
            }
            CandidateRepeater(
                poolId = row.id,
                callsign = row.callsign,
                name = row.name,
                rxHz = row.rxHz,
                txHz = row.txHz,
                mode = mode,
                colorCode = if (mode == RepeaterMode.FM) null else row.colorCode,
                rxTone = row.rxTone?.let(Tone::parse),
                txTone = row.txTone?.let(Tone::parse),
                location = row.location,
                city = row.city,
                region = row.region,
                country = row.country,
                network = row.network,
                talkgroupPlan = plan.map { entry ->
                    val talkgroup = talkgroups.getOrPut(StableIds.talkgroup(entry.network, entry.number)) {
                        CandidateTalkgroup(entry.network, entry.number, entry.name)
                    }
                    TalkgroupPlanEntry(talkgroup.id, if (entry.timeslot == 1) Timeslot.TS1 else Timeslot.TS2)
                }.distinct(),
                sourceIds = row.sourceIds,
            )
        }
        val simplex = if (!query.includeSimplex) emptyList() else repository.simplexCandidates(viewerId, query).mapNotNull { row ->
            val mode = SimplexMode.valueOf(row.mode)
            if ((mode == SimplexMode.DMR && !dmrWanted) || (mode == SimplexMode.FM && !fmWanted)) return@mapNotNull null
            if (mode == SimplexMode.DMR && row.colorCode == null) {
                report += selectEntry("MISSING_COLOR_CODE", row.name, "a DMR simplex channel without a color code is left out")
                return@mapNotNull null
            }
            CandidateSimplex(
                poolId = row.id,
                name = row.name,
                freqHz = row.freqHz,
                mode = mode,
                colorCode = if (mode == SimplexMode.FM) null else row.colorCode,
                rxTone = row.rxTone?.let(Tone::parse),
                txTone = row.txTone?.let(Tone::parse),
                sourceIds = row.sourceIds,
            )
        }
        return CandidateSelection(CandidateSet(repeaters, simplex, talkgroups.values.toList()), report)
    }

    private fun selectEntry(code: String, subject: String, detail: String) =
        ReportEntry(Severity.WARN, ReportStage.SELECT, code, subject, detail)

    fun counts(): Map<String, Long> = repository.counts()

    /** The talkgroup the viewer can see on [network] with [number], as a candidate; null for none. */
    fun visibleTalkgroup(viewerId: Long, network: String, number: Int): CandidateTalkgroup? =
        repository.visibleTalkgroup(viewerId, network, number)

    /** The networks of the talkgroups the viewer can see, for choosing one. */
    fun talkgroupNetworks(viewerId: Long): List<String> = repository.talkgroupNetworks(viewerId)

    /** What one user's pool holds, for the dashboard. */
    fun counts(viewerId: Long): PoolCounts = repository.counts(viewerId)

    fun datafill(): CatalogDatafill = datafill

    /**
     * Same owner scope and frequencies (in the query), and the same callsign in any case or
     * positions within the match radius. Records without a callsign match by position only.
     * Active repeaters are preferred.
     */
    private fun matchRepeater(origin: BatchOrigin, f: RepeaterFields): Long? {
        val here = f.location()
        return repository.repeaterCandidates(origin, f.rxHz, f.txHz).firstOrNull { c ->
            (c.callsign != null && f.callsign != null && c.callsign.equals(f.callsign, ignoreCase = true)) ||
                (here != null && c.location != null && here.distanceKmTo(c.location) <= datafill.matchRadiusKm)
        }?.id
    }

    /** The plan of the highest-priority source that gives one: a plan is always one source's (ADR-0012). */
    private fun sourcePlan(plans: List<PlanEntry>): List<PlanEntry> {
        val first = plans.firstOrNull() ?: return emptyList()
        return plans.filter { it.sourceName == first.sourceName && it.priority == first.priority }
    }

    private fun recomputeRepeater(id: Long, now: Instant): List<FieldConflict> {
        val records = repository.repeaterProvenance(id)
        if (records.isEmpty()) {
            repository.deleteRepeater(id)
            return emptyList()
        }
        val ordered = precedence(records)
        val retiredAt = if (records.none { it.active }) records.mapNotNull { it.retiredAt }.max() else null
        repository.updateRepeater(id, RepeaterFields.merge(ordered.map { it.fields }), retiredAt, now)
        return conflicts(records, RepeaterFields.COMPARED)
    }

    private fun recomputeSimplex(id: Long, now: Instant) {
        val records = repository.simplexProvenance(id)
        if (records.isEmpty()) {
            repository.deleteSimplex(id)
            return
        }
        val retiredAt = if (records.none { it.active }) records.mapNotNull { it.retiredAt }.max() else null
        repository.updateSimplex(id, SimplexFields.merge(precedence(records).map { it.fields }), retiredAt, now)
    }
}
