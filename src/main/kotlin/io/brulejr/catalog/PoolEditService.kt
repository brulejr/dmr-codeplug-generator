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

import io.brulejr.pluginapi.place.Places
import io.brulejr.pluginapi.source.RepeaterStatus
import java.time.Clock
import java.time.Instant
import org.springframework.transaction.support.TransactionTemplate

/**
 * Pool editing (ADR-0022): each user's edits, hidden rows and talkgroup plans over the merged
 * pool, and rows they add by hand. Every method acts for [viewer] on a row they may see, and
 * throws [NoSuchElementException] for one they may not, [PoolEditException] for a refused edit.
 */
class PoolEditService(
    private val catalog: CatalogService,
    private val repository: CatalogRepository,
    private val edits: PoolEditRepository,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {

    // --- repeaters -----------------------------------------------------------------------

    /**
     * Edits fields: [changes] maps a field to what the user typed, blank or null for no value.
     * A value equal to the merged one removes that field's edit. Rows added by hand are changed
     * in place.
     */
    fun editRepeater(viewer: Long, id: Long, changes: Map<String, String?>): RepeaterDetail {
        val detail = repeater(viewer, id)
        val normalized = withRegion(normalize(changes, REPEATER_EDITABLE)) { detail.fields.country }
        val result = detail.fields.withEdits(normalized)
        if ((result.lat == null) != (result.lon == null)) {
            throw PoolEditException(mapOf((if (result.lat == null) "lat" else "lon") to "is needed with the other coordinate"))
        }
        val now = Instant.now(clock)
        transactions.executeWithoutResult {
            if (detail.manual) {
                repository.updateRepeater(id, result, null, now)
            } else {
                val edit = edits.repeaterEdit(viewer, id) ?: PoolEdit()
                edits.saveRepeaterEdit(viewer, id, edit.copy(fields = layered(edit.fields, normalized) { detail.merged.valueOf(it) }), now)
            }
        }
        return repeater(viewer, id)
    }

    /** Removes the edit of [field] ("plan" for the talkgroup plan), so the merged value shows again. */
    fun undoRepeater(viewer: Long, id: Long, field: String): RepeaterDetail {
        val detail = repeater(viewer, id)
        if (detail.manual) throw PoolEditException(mapOf(field to "cannot be undone on a repeater you added; change it instead"))
        val edit = edits.repeaterEdit(viewer, id) ?: return detail
        val undone = if (field == "plan") edit.copy(planEdited = false) else edit.copy(fields = edit.fields - field)
        transactions.executeWithoutResult { edits.saveRepeaterEdit(viewer, id, undone, Instant.now(clock)) }
        return repeater(viewer, id)
    }

    fun hideRepeater(viewer: Long, id: Long, hidden: Boolean): RepeaterDetail {
        repeater(viewer, id)
        val edit = edits.repeaterEdit(viewer, id) ?: PoolEdit()
        transactions.executeWithoutResult { edits.saveRepeaterEdit(viewer, id, edit.copy(hidden = hidden), Instant.now(clock)) }
        return repeater(viewer, id)
    }

    /** Makes [entries] the user's own plan for the repeater, in place of the sources' plan. */
    fun setPlan(viewer: Long, id: Long, entries: List<PlanInput>): RepeaterDetail {
        val detail = repeater(viewer, id)
        if (!detail.digital) throw PoolEditException(mapOf("plan" to "is only for DMR repeaters"))
        entries.forEachIndexed { i, entry ->
            entry.errors().takeIf { it.isNotEmpty() }?.let { errors ->
                throw PoolEditException(errors.mapKeys { (field, _) -> if (entries.size == 1) "plan.$field" else "plan[$i].$field" })
            }
        }
        val now = Instant.now(clock)
        transactions.executeWithoutResult {
            val edit = edits.repeaterEdit(viewer, id) ?: PoolEdit()
            edits.saveRepeaterEdit(viewer, id, edit.copy(planEdited = true), now)
            val unique = entries.fold(listOf<PlanInput>()) { kept, e -> if (kept.any { it.sameSlot(e) }) kept else kept + e }
            edits.replacePlan(viewer, id, unique.map { talkgroupId(viewer, it) to it.timeslot })
        }
        return repeater(viewer, id)
    }

    /** Adds one talkgroup to the plan in use, which becomes the user's own. */
    fun addToPlan(viewer: Long, id: Long, entry: PlanInput): RepeaterDetail {
        val plan = repeater(viewer, id).plan.map(PlanInput::of)
        if (plan.any { it.sameSlot(entry) }) throw PoolEditException(mapOf("plan.number" to "is already on timeslot ${entry.timeslot}"))
        entry.errors().takeIf { it.isNotEmpty() }?.let { throw PoolEditException(it.mapKeys { (field, _) -> "plan.$field" }) }
        return setPlan(viewer, id, plan + entry)
    }

    /** Removes one talkgroup from the plan in use, which becomes the user's own. */
    fun removeFromPlan(viewer: Long, id: Long, timeslot: Int, talkgroupId: Long): RepeaterDetail {
        val plan = repeater(viewer, id).plan
        return setPlan(viewer, id, plan.filterNot { it.timeslot == timeslot && it.talkgroupId == talkgroupId }.map(PlanInput::of))
    }

    /**
     * Adds a repeater by hand: private to [viewer], never matched by a source. [input] holds
     * `rxMhz`, `txMhz` and `mode` beside the editable fields. Returns the new row's id.
     */
    fun addRepeater(viewer: Long, input: Map<String, String?>): Long {
        val errors = linkedMapOf<String, String>()
        fun <T> read(field: String, parse: () -> T): T? =
            try { parse() } catch (e: IllegalArgumentException) { errors[field] = e.message ?: "is not valid"; null }
        val rxHz = read("rxMhz") { parseMhz(input["rxMhz"]) }
        val txHz = read("txMhz") { parseMhz(input["txMhz"]) }
        val mode = read("mode") {
            input["mode"]?.trim()?.uppercase().takeIf { it in setOf("DMR", "FM", "MIXED") }
                ?: throw IllegalArgumentException("must be DMR, FM or MIXED")
        }
        val values = withRegion(REPEATER_EDITABLE.associateWith { field -> read(field) { normalizeField(field, input[field]) } }) { null }
        if (errors.isEmpty() && (values["lat"] == null) != (values["lon"] == null)) {
            errors[if (values["lat"] == null) "lat" else "lon"] = "is needed with the other coordinate"
        }
        if (errors.isEmpty() && mode != "FM" && values["colorCode"] == null) errors["colorCode"] = "is required for DMR"
        if (errors.isNotEmpty()) throw PoolEditException(errors)
        val fields = RepeaterFields(
            callsign = null, name = "", rxHz = rxHz!!, txHz = txHz!!, mode = mode!!,
            status = RepeaterStatus.UNKNOWN.name,
        ).withEdits(values)
        val now = Instant.now(clock)
        return transactions.execute {
            val id = repository.insertRepeater(viewer, fields, now, manual = true)
            // A DMR repeater added by hand has its own plan from the start, empty until filled.
            if (mode != "FM") edits.saveRepeaterEdit(viewer, id, PoolEdit(planEdited = true), now)
            id
        }!!
    }

    /** Deletes a repeater the user added by hand. */
    fun deleteRepeater(viewer: Long, id: Long) {
        if (!repeater(viewer, id).manual) throw PoolEditException(mapOf("id" to "only repeaters you added can be deleted; hide it instead"))
        repository.deleteRepeater(id)
    }

    // --- simplex channels ----------------------------------------------------------------

    fun editSimplex(viewer: Long, id: Long, changes: Map<String, String?>): SimplexDetail {
        val detail = simplex(viewer, id)
        val normalized = normalize(changes, SIMPLEX_EDITABLE)
        val now = Instant.now(clock)
        transactions.executeWithoutResult {
            if (detail.manual) {
                repository.updateSimplex(id, detail.fields.withEdits(normalized), null, now)
            } else {
                val edit = edits.simplexEdit(viewer, id) ?: PoolEdit()
                edits.saveSimplexEdit(viewer, id, edit.copy(fields = layered(edit.fields, normalized) { detail.merged.valueOf(it) }), now)
            }
        }
        return simplex(viewer, id)
    }

    fun undoSimplex(viewer: Long, id: Long, field: String): SimplexDetail {
        val detail = simplex(viewer, id)
        if (detail.manual) throw PoolEditException(mapOf(field to "cannot be undone on a channel you added; change it instead"))
        val edit = edits.simplexEdit(viewer, id) ?: return detail
        transactions.executeWithoutResult { edits.saveSimplexEdit(viewer, id, edit.copy(fields = edit.fields - field), Instant.now(clock)) }
        return simplex(viewer, id)
    }

    fun hideSimplex(viewer: Long, id: Long, hidden: Boolean): SimplexDetail {
        simplex(viewer, id)
        val edit = edits.simplexEdit(viewer, id) ?: PoolEdit()
        transactions.executeWithoutResult { edits.saveSimplexEdit(viewer, id, edit.copy(hidden = hidden), Instant.now(clock)) }
        return simplex(viewer, id)
    }

    /** Adds a simplex channel by hand; [input] holds `mhz` and `mode` beside the editable fields. */
    fun addSimplex(viewer: Long, input: Map<String, String?>): Long {
        val errors = linkedMapOf<String, String>()
        fun <T> read(field: String, parse: () -> T): T? =
            try { parse() } catch (e: IllegalArgumentException) { errors[field] = e.message ?: "is not valid"; null }
        val hz = read("mhz") { parseMhz(input["mhz"]) }
        val mode = read("mode") {
            input["mode"]?.trim()?.uppercase().takeIf { it in setOf("DMR", "FM") } ?: throw IllegalArgumentException("must be DMR or FM")
        }
        val values = SIMPLEX_EDITABLE.associateWith { field -> read(field) { normalizeField(field, input[field]) } }
        if (errors.isEmpty() && mode == "DMR" && values["colorCode"] == null) errors["colorCode"] = "is required for DMR"
        if (errors.isNotEmpty()) throw PoolEditException(errors)
        val fields = SimplexFields(name = "", freqHz = hz!!, mode = mode!!).withEdits(values)
        return repository.insertSimplex(viewer, fields, Instant.now(clock), manual = true)
    }

    fun deleteSimplex(viewer: Long, id: Long) {
        if (!simplex(viewer, id).manual) throw PoolEditException(mapOf("id" to "only channels you added can be deleted; hide it instead"))
        repository.deleteSimplex(id)
    }

    // --- shared --------------------------------------------------------------------------

    private fun repeater(viewer: Long, id: Long): RepeaterDetail =
        catalog.repeater(viewer, id) ?: throw NoSuchElementException("no repeater $id")

    private fun simplex(viewer: Long, id: Long): SimplexDetail =
        catalog.simplexChannel(viewer, id) ?: throw NoSuchElementException("no simplex channel $id")

    /** What the user typed, checked and in stored form; all errors at once. */
    private fun normalize(changes: Map<String, String?>, editable: List<String>): Map<String, String?> {
        val errors = linkedMapOf<String, String>()
        val normalized = linkedMapOf<String, String?>()
        changes.forEach { (field, raw) ->
            if (field !in editable) {
                errors[field] = "is not a field you can edit"
            } else {
                try {
                    normalized[field] = normalizeField(field, raw)
                } catch (e: IllegalArgumentException) {
                    errors[field] = e.message ?: "is not valid"
                }
            }
        }
        if (errors.isNotEmpty()) throw PoolEditException(errors)
        return normalized
    }

    /** [values] with its region normalized for the country edited alongside it, else [country] (ADR-0027). */
    private fun withRegion(values: Map<String, String?>, country: () -> String?): Map<String, String?> {
        if (!values.containsKey("region")) return values
        val region = Places.region(values["region"], if (values.containsKey("country")) values["country"] else country())
        return values + ("region" to region)
    }

    /** [current] edits with [changes] applied: a change back to the merged value drops that edit. */
    private fun layered(current: Map<String, String?>, changes: Map<String, String?>, merged: (String) -> String?): Map<String, String?> {
        val result = current.toMutableMap()
        changes.forEach { (field, value) -> if (value == merged(field)) result.remove(field) else result[field] = value }
        return result
    }

    /** A talkgroup the user can see, or a new one of their own. */
    private fun talkgroupId(viewer: Long, entry: PlanInput): Long =
        (Places.network(entry.network) ?: entry.network.trim()).let { network ->
            edits.visibleTalkgroup(viewer, network, entry.number)
                ?: repository.upsertTalkgroup(viewer, network, entry.number, entry.name?.trim()?.ifEmpty { null }, null)
        }
}
