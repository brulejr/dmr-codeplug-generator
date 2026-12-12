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

import io.brulejr.pluginapi.radio.GeoPoint
import org.springframework.jdbc.core.simple.JdbcClient
import tools.jackson.databind.json.JsonMapper
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

/**
 * SQL for the pool (PLAN.md §6.1). Plain SQL rather than Spring Data repositories: merging is
 * set-based and keeps each source's values as JSONB (ADR-0019). Callers hold the transaction.
 */
class CatalogRepository(private val jdbc: JdbcClient, private val json: JsonMapper) {

    /** Serializes merges for the rest of the transaction, so two runs never match the same new repeater twice. */
    fun lockMerges() {
        jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", MERGE_LOCK).query().singleRow()
    }

    // --- repeaters -----------------------------------------------------------------------

    /** This source's records: native key to repeater id. */
    fun repeaterKeys(sourceId: Long): Map<String, Long> =
        jdbc.sql("SELECT native_key, repeater_id FROM repeater_provenance WHERE source_id = :source")
            .param("source", sourceId)
            .query { rs, _ -> rs.getString("native_key") to rs.getLong("repeater_id") }
            .list().toMap()

    /** Repeaters in the owner scope on these frequencies, not yet claimed by this run of the source. */
    fun repeaterCandidates(origin: BatchOrigin, rxHz: Long, txHz: Long): List<MatchCandidate> =
        jdbc.sql(
            """
            SELECT r.id, r.callsign, r.lat, r.lon, r.retired_at FROM repeater r
            WHERE r.owner_id IS NOT DISTINCT FROM :owner AND r.rx_hz = :rx AND r.tx_hz = :tx AND NOT r.manual
              AND NOT EXISTS (SELECT 1 FROM repeater_provenance p
                              WHERE p.repeater_id = r.id AND p.source_id = :source AND p.last_run_id = :run)
            ORDER BY (r.retired_at IS NULL) DESC, r.id
            """,
        )
            .param("owner", origin.ownerId).param("rx", rxHz).param("tx", txHz)
            .param("source", origin.sourceId).param("run", origin.runId)
            .query { rs, _ ->
                MatchCandidate(rs.getLong("id"), rs.getString("callsign"), location(rs), rs.getTimestamp("retired_at") != null)
            }
            .list()

    /** A new row; a [manual] one is added by hand (ADR-0022) and never matched by a source. */
    fun insertRepeater(ownerId: Long?, f: RepeaterFields, now: Instant, manual: Boolean = false): Long =
        jdbc.sql(
            """
            INSERT INTO repeater (owner_id, callsign, name, rx_hz, tx_hz, mode, color_code, rx_tone, tx_tone,
                                  lat, lon, city, region, country, network, status, updated_at, manual)
            VALUES (:owner, :callsign, :name, :rx, :tx, :mode, :cc, :rxTone, :txTone,
                    :lat, :lon, :city, :region, :country, :network, :status, :now, :manual)
            RETURNING id
            """,
        ).param("owner", ownerId).repeaterParams(f).param("now", Timestamp.from(now)).param("manual", manual)
            .query(Long::class.java).single()

    fun updateRepeater(id: Long, f: RepeaterFields, retiredAt: Instant?, now: Instant) {
        jdbc.sql(
            """
            UPDATE repeater SET callsign = :callsign, name = :name, rx_hz = :rx, tx_hz = :tx, mode = :mode,
                color_code = :cc, rx_tone = :rxTone, tx_tone = :txTone, lat = :lat, lon = :lon, city = :city,
                region = :region, country = :country, network = :network, status = :status,
                retired_at = :retired, updated_at = :now
            WHERE id = :id
            """,
        ).param("id", id).repeaterParams(f).param("retired", retiredAt?.let { Timestamp.from(it) })
            .param("now", Timestamp.from(now)).update()
    }

    fun deleteRepeater(id: Long) {
        jdbc.sql("DELETE FROM repeater WHERE id = :id").param("id", id).update()
    }

    /** Records or refreshes this source's record of a repeater, active again if it was retired. */
    fun upsertRepeaterProvenance(origin: BatchOrigin, key: String, repeaterId: Long, f: RepeaterFields, now: Instant) {
        jdbc.sql(
            """
            INSERT INTO repeater_provenance (source_id, native_key, repeater_id, last_run_id, fields, last_seen_at)
            VALUES (:source, :key, :repeater, :run, CAST(:fields AS jsonb), :now)
            ON CONFLICT (source_id, native_key) DO UPDATE SET repeater_id = EXCLUDED.repeater_id,
                last_run_id = EXCLUDED.last_run_id, fields = EXCLUDED.fields, last_seen_at = EXCLUDED.last_seen_at,
                missed_runs = 0, retired_at = NULL
            """,
        ).param("source", origin.sourceId).param("key", key).param("repeater", repeaterId).param("run", origin.runId)
            .param("fields", json.writeValueAsString(f)).param("now", Timestamp.from(now)).update()
    }

    /** Every source's record of a repeater, with the source's name and priority. */
    fun repeaterProvenance(repeaterId: Long): List<Provenance<RepeaterFields>> =
        jdbc.sql(
            """
            SELECT p.*, s.name AS source_name, s.priority FROM repeater_provenance p JOIN source s ON s.id = p.source_id
            WHERE p.repeater_id = :id ORDER BY s.priority DESC, p.last_seen_at DESC
            """,
        ).param("id", repeaterId)
            .query { rs, _ -> provenance(rs, json.readValue(rs.getString("fields"), RepeaterFields::class.java)) }
            .list()

    // --- simplex -------------------------------------------------------------------------

    fun simplexKeys(sourceId: Long): Map<String, Long> =
        jdbc.sql("SELECT native_key, simplex_channel_id FROM simplex_channel_provenance WHERE source_id = :source")
            .param("source", sourceId)
            .query { rs, _ -> rs.getString("native_key") to rs.getLong("simplex_channel_id") }
            .list().toMap()

    /** A channel in the owner scope with this frequency, mode and name (any case), not claimed by this run. */
    fun simplexMatch(origin: BatchOrigin, f: SimplexFields): Long? =
        jdbc.sql(
            """
            SELECT c.id FROM simplex_channel c
            WHERE c.owner_id IS NOT DISTINCT FROM :owner AND c.freq_hz = :freq AND c.mode = :mode AND NOT c.manual
              AND lower(c.name) = lower(:name)
              AND NOT EXISTS (SELECT 1 FROM simplex_channel_provenance p
                              WHERE p.simplex_channel_id = c.id AND p.source_id = :source AND p.last_run_id = :run)
            ORDER BY (c.retired_at IS NULL) DESC, c.id LIMIT 1
            """,
        ).param("owner", origin.ownerId).param("freq", f.freqHz).param("mode", f.mode).param("name", f.name)
            .param("source", origin.sourceId).param("run", origin.runId)
            .query(Long::class.java).optional().orElse(null)

    fun insertSimplex(ownerId: Long?, f: SimplexFields, now: Instant, manual: Boolean = false): Long =
        jdbc.sql(
            """
            INSERT INTO simplex_channel (owner_id, name, freq_hz, mode, color_code, rx_tone, tx_tone, updated_at, manual)
            VALUES (:owner, :name, :freq, :mode, :cc, :rxTone, :txTone, :now, :manual) RETURNING id
            """,
        ).param("owner", ownerId).simplexParams(f).param("now", Timestamp.from(now)).param("manual", manual)
            .query(Long::class.java).single()

    fun updateSimplex(id: Long, f: SimplexFields, retiredAt: Instant?, now: Instant) {
        jdbc.sql(
            """
            UPDATE simplex_channel SET name = :name, freq_hz = :freq, mode = :mode, color_code = :cc,
                rx_tone = :rxTone, tx_tone = :txTone, retired_at = :retired, updated_at = :now
            WHERE id = :id
            """,
        ).param("id", id).simplexParams(f).param("retired", retiredAt?.let { Timestamp.from(it) })
            .param("now", Timestamp.from(now)).update()
    }

    fun deleteSimplex(id: Long) {
        jdbc.sql("DELETE FROM simplex_channel WHERE id = :id").param("id", id).update()
    }

    fun upsertSimplexProvenance(origin: BatchOrigin, key: String, channelId: Long, f: SimplexFields, now: Instant) {
        jdbc.sql(
            """
            INSERT INTO simplex_channel_provenance (source_id, native_key, simplex_channel_id, last_run_id, fields, last_seen_at)
            VALUES (:source, :key, :channel, :run, CAST(:fields AS jsonb), :now)
            ON CONFLICT (source_id, native_key) DO UPDATE SET simplex_channel_id = EXCLUDED.simplex_channel_id,
                last_run_id = EXCLUDED.last_run_id, fields = EXCLUDED.fields, last_seen_at = EXCLUDED.last_seen_at,
                missed_runs = 0, retired_at = NULL
            """,
        ).param("source", origin.sourceId).param("key", key).param("channel", channelId).param("run", origin.runId)
            .param("fields", json.writeValueAsString(f)).param("now", Timestamp.from(now)).update()
    }

    fun simplexProvenance(channelId: Long): List<Provenance<SimplexFields>> =
        jdbc.sql(
            """
            SELECT p.*, s.name AS source_name, s.priority FROM simplex_channel_provenance p JOIN source s ON s.id = p.source_id
            WHERE p.simplex_channel_id = :id ORDER BY s.priority DESC, p.last_seen_at DESC
            """,
        ).param("id", channelId)
            .query { rs, _ -> provenance(rs, json.readValue(rs.getString("fields"), SimplexFields::class.java)) }
            .list()

    // --- both: records this run did not report ------------------------------------------

    /**
     * Records of the source that this run did not report: retired now for a snapshot; for a
     * feed, counted as missed and retired once missed [retireAfter] runs in a row. Returns the
     * repeater and simplex ids whose records were retired.
     */
    fun retireMissing(origin: BatchOrigin, retireAfter: Int, now: Instant): PoolRows {
        fun retire(table: String, idColumn: String): Set<Long> =
            jdbc.sql(
                """
                UPDATE $table SET missed_runs = missed_runs + 1,
                    retired_at = CASE WHEN :snapshot OR missed_runs + 1 >= :after THEN CAST(:now AS timestamptz) END
                WHERE source_id = :source AND last_run_id <> :run AND retired_at IS NULL
                RETURNING $idColumn, retired_at
                """,
            ).param("snapshot", origin.snapshot).param("after", retireAfter).param("now", Timestamp.from(now))
                .param("source", origin.sourceId).param("run", origin.runId)
                .query { rs, _ -> rs.getLong(idColumn) to (rs.getTimestamp("retired_at") != null) }
                .list().filter { it.second }.map { it.first }.toSet()
        return PoolRows(retire("repeater_provenance", "repeater_id"), retire("simplex_channel_provenance", "simplex_channel_id"))
    }

    /** Every pool row the source has a record of. */
    fun rowsOf(sourceId: Long): PoolRows = PoolRows(
        jdbc.sql("SELECT repeater_id FROM repeater_provenance WHERE source_id = :s").param("s", sourceId)
            .query(Long::class.java).list().filterNotNull().toSet(),
        jdbc.sql("SELECT simplex_channel_id FROM simplex_channel_provenance WHERE source_id = :s").param("s", sourceId)
            .query(Long::class.java).list().filterNotNull().toSet(),
    )

    // --- talkgroups ----------------------------------------------------------------------

    /** The talkgroup's id in the owner scope, created if new; a name or category given replaces the stored one. */
    fun upsertTalkgroup(ownerId: Long?, network: String, number: Int, name: String?, category: String?): Long {
        val conflict = if (ownerId == null) "((lower(network)), number) WHERE owner_id IS NULL"
        else "(owner_id, (lower(network)), number) WHERE owner_id IS NOT NULL"
        return jdbc.sql(
            """
            INSERT INTO talkgroup (owner_id, network, number, name, category) VALUES (:owner, :network, :number, :name, :category)
            ON CONFLICT $conflict DO UPDATE SET name = COALESCE(EXCLUDED.name, talkgroup.name),
                category = COALESCE(EXCLUDED.category, talkgroup.category)
            RETURNING id
            """,
        ).param("owner", ownerId).param("network", network).param("number", number).param("name", name)
            .param("category", category).query(Long::class.java).single()
    }

    /** Replaces the source's plan for a repeater: (talkgroup id, timeslot 1 or 2, kind) entries. */
    fun replacePlan(origin: BatchOrigin, repeaterId: Long, entries: List<Triple<Long, Int, String>>) {
        deletePlans(origin.sourceId, setOf(repeaterId))
        entries.distinct().forEach { (talkgroupId, timeslot, kind) ->
            jdbc.sql(
                """
                INSERT INTO talkgroup_assignment (repeater_id, talkgroup_id, timeslot, source_id, kind, last_run_id)
                VALUES (:repeater, :tg, :slot, :source, :kind, :run) ON CONFLICT DO NOTHING
                """,
            ).param("repeater", repeaterId).param("tg", talkgroupId).param("slot", timeslot)
                .param("source", origin.sourceId).param("kind", kind).param("run", origin.runId).update()
        }
    }

    fun deletePlans(sourceId: Long, repeaterIds: Set<Long>) {
        if (repeaterIds.isEmpty()) return
        jdbc.sql("DELETE FROM talkgroup_assignment WHERE source_id = :source AND repeater_id IN (:ids)")
            .param("source", sourceId).param("ids", repeaterIds).update()
    }

    fun plans(repeaterId: Long): List<PlanEntry> =
        jdbc.sql(
            """
            SELECT s.name AS source_name, s.priority, a.timeslot, t.network, t.number, t.name, a.kind, t.id AS talkgroup_id
            FROM talkgroup_assignment a JOIN talkgroup t ON t.id = a.talkgroup_id JOIN source s ON s.id = a.source_id
            WHERE a.repeater_id = :id ORDER BY s.priority DESC, s.name, a.timeslot, t.number
            """,
        ).param("id", repeaterId)
            .query { rs, _ ->
                PlanEntry(
                    rs.getString("source_name"), rs.getInt("priority"), rs.getInt("timeslot"), rs.getString("network"),
                    rs.getInt("number"), rs.getString("name"), rs.getString("kind"), rs.getLong("talkgroup_id"),
                )
            }
            .list()

    // --- reading the pool, scoped to a viewer -------------------------------------------

    fun repeaters(viewerId: Long, filter: PoolFilter, limit: Int): PoolPage<RepeaterSummary> {
        val where = mutableListOf("TRUE")
        val params = mutableMapOf<String, Any>("viewer" to viewerId, "limit" to limit + 1)
        filter.q?.let {
            where += "(r.callsign ILIKE :like OR r.name ILIKE :like OR r.city ILIKE :like OR r.region ILIKE :like)"
            params["like"] = like(it)
        }
        filter.mode?.let { where += "r.mode = :mode"; params["mode"] = it }
        filter.country?.let { where += "r.country = :country"; params["country"] = it }
        filter.network?.let { where += "lower(r.network) = lower(:network)"; params["network"] = it }
        if (!filter.includeRetired) where += "r.retired_at IS NULL"
        if (!filter.includeHidden) where += "NOT r.hidden"
        val rows = jdbc.sql(
            """
            SELECT r.*, (SELECT count(*) FROM repeater_provenance p WHERE p.repeater_id = r.id AND p.retired_at IS NULL) AS sources,
                   (SELECT array_agg(s.name ORDER BY s.priority DESC, s.name) FROM repeater_provenance p JOIN source s ON s.id = p.source_id
                    WHERE p.repeater_id = r.id AND p.retired_at IS NULL) AS source_names,
                   $PLAN_SIZE AS talkgroups
            FROM $POOL_REPEATERS WHERE ${where.joinToString(" AND ")}
            ORDER BY r.country NULLS LAST, r.region NULLS LAST, r.city NULLS LAST, r.callsign, r.rx_hz, r.id
            LIMIT :limit
            """,
        ).params(params).query { rs, _ ->
            RepeaterSummary(
                id = rs.getLong("id"),
                callsign = rs.getString("callsign"),
                name = rs.getString("name"),
                rxHz = rs.getLong("rx_hz"),
                txHz = rs.getLong("tx_hz"),
                mode = rs.getString("mode"),
                colorCode = rs.getObject("color_code")?.let { (it as Number).toInt() },
                city = rs.getString("city"),
                region = rs.getString("region"),
                country = rs.getString("country"),
                network = rs.getString("network"),
                owned = rs.getObject("owner_id") != null,
                retired = rs.getTimestamp("retired_at") != null,
                sources = rs.getInt("sources"),
                edited = rs.getBoolean("edited"),
                hidden = rs.getBoolean("hidden"),
                manual = rs.getBoolean("manual"),
                talkgroups = rs.getInt("talkgroups"),
                sourceNames = names(rs),
            )
        }.list()
        return PoolPage(rows.take(limit), rows.size > limit)
    }

    /** A row the viewer may see, its merged values in both [RepeaterDetail.merged] and [RepeaterDetail.fields]. */
    fun repeater(viewerId: Long, id: Long): RepeaterDetail? =
        jdbc.sql("SELECT * FROM repeater WHERE id = :id AND (owner_id IS NULL OR owner_id = :viewer)")
            .param("id", id).param("viewer", viewerId)
            .query { rs, _ ->
                val fields = RepeaterFields(
                        callsign = rs.getString("callsign"),
                        name = rs.getString("name"),
                        rxHz = rs.getLong("rx_hz"),
                        txHz = rs.getLong("tx_hz"),
                        mode = rs.getString("mode"),
                        colorCode = rs.getObject("color_code")?.let { (it as Number).toInt() },
                        rxTone = rs.getString("rx_tone"),
                        txTone = rs.getString("tx_tone"),
                        lat = rs.getObject("lat") as Double?,
                        lon = rs.getObject("lon") as Double?,
                        city = rs.getString("city"),
                        region = rs.getString("region"),
                        country = rs.getString("country"),
                        network = rs.getString("network"),
                        status = rs.getString("status"),
                    )
                RepeaterDetail(
                    id = rs.getLong("id"),
                    owned = rs.getObject("owner_id") != null,
                    manual = rs.getBoolean("manual"),
                    merged = fields,
                    fields = fields,
                    edits = emptyMap(),
                    hidden = false,
                    planEdited = false,
                    retiredAt = rs.getTimestamp("retired_at")?.toInstant(),
                    updatedAt = rs.getTimestamp("updated_at").toInstant(),
                    provenance = emptyList(),
                    plans = emptyList(),
                    plan = emptyList(),
                    conflicts = emptyList(),
                )
            }
            .optional().orElse(null)

    fun simplex(viewerId: Long, filter: PoolFilter, limit: Int): PoolPage<SimplexSummary> {
        val where = mutableListOf("TRUE")
        val params = mutableMapOf<String, Any>("viewer" to viewerId, "limit" to limit + 1)
        filter.q?.let { where += "c.name ILIKE :like"; params["like"] = like(it) }
        filter.mode?.let { where += "c.mode = :mode"; params["mode"] = it }
        if (!filter.includeRetired) where += "c.retired_at IS NULL"
        if (!filter.includeHidden) where += "NOT c.hidden"
        val rows = jdbc.sql(
            """
            SELECT c.*, (SELECT count(*) FROM simplex_channel_provenance p
                         WHERE p.simplex_channel_id = c.id AND p.retired_at IS NULL) AS sources,
                   (SELECT array_agg(s.name ORDER BY s.priority DESC, s.name) FROM simplex_channel_provenance p JOIN source s ON s.id = p.source_id
                    WHERE p.simplex_channel_id = c.id AND p.retired_at IS NULL) AS source_names
            FROM $POOL_SIMPLEX WHERE ${where.joinToString(" AND ")}
            ORDER BY c.freq_hz, c.name, c.id LIMIT :limit
            """,
        ).params(params).query { rs, _ ->
            SimplexSummary(
                id = rs.getLong("id"),
                name = rs.getString("name"),
                freqHz = rs.getLong("freq_hz"),
                mode = rs.getString("mode"),
                colorCode = rs.getObject("color_code")?.let { (it as Number).toInt() },
                rxTone = rs.getString("rx_tone"),
                txTone = rs.getString("tx_tone"),
                owned = rs.getObject("owner_id") != null,
                retired = rs.getTimestamp("retired_at") != null,
                sources = rs.getInt("sources"),
                edited = rs.getBoolean("edited"),
                hidden = rs.getBoolean("hidden"),
                manual = rs.getBoolean("manual"),
                sourceNames = names(rs),
            )
        }.list()
        return PoolPage(rows.take(limit), rows.size > limit)
    }

    /** A simplex channel the viewer may see, its merged values in both [SimplexDetail.merged] and [SimplexDetail.fields]. */
    fun simplexChannel(viewerId: Long, id: Long): SimplexDetail? =
        jdbc.sql("SELECT * FROM simplex_channel WHERE id = :id AND (owner_id IS NULL OR owner_id = :viewer)")
            .param("id", id).param("viewer", viewerId)
            .query { rs, _ ->
                val fields = SimplexFields(
                    name = rs.getString("name"),
                    freqHz = rs.getLong("freq_hz"),
                    mode = rs.getString("mode"),
                    colorCode = rs.getObject("color_code")?.let { (it as Number).toInt() },
                    rxTone = rs.getString("rx_tone"),
                    txTone = rs.getString("tx_tone"),
                )
                SimplexDetail(
                    id = rs.getLong("id"),
                    owned = rs.getObject("owner_id") != null,
                    manual = rs.getBoolean("manual"),
                    merged = fields,
                    fields = fields,
                    edits = emptyMap(),
                    hidden = false,
                    retiredAt = rs.getTimestamp("retired_at")?.toInstant(),
                    updatedAt = rs.getTimestamp("updated_at").toInstant(),
                    provenance = emptyList(),
                    conflicts = emptyList(),
                )
            }
            .optional().orElse(null)

    /** What [viewerId] can see in the pool: shared rows and their own. */
    // --- selecting candidates for a generation (ADR-0011, ADR-0024) -----------------------

    fun repeaterCandidates(viewerId: Long, query: CandidateQuery): List<RepeaterCandidateRow> {
        val where = mutableListOf("r.retired_at IS NULL", "NOT r.hidden")
        val params = mutableMapOf<String, Any>("viewer" to viewerId, "manual" to query.includeManual)
        if (query.sourceIds.isEmpty()) {
            where += "(NOT r.manual OR :manual)"
        } else {
            where += "(EXISTS (SELECT 1 FROM repeater_provenance p WHERE p.repeater_id = r.id AND p.retired_at IS NULL " +
                "AND p.source_id IN (:sources)) OR (r.manual AND :manual))"
            params["sources"] = query.sourceIds
        }
        query.country?.let { where += "lower(trim(r.country)) = :country"; params["country"] = it.trim().lowercase() }
        if (query.regions.isNotEmpty()) {
            where += "lower(trim(r.region)) IN (:regions)"
            params["regions"] = query.regions.map { it.trim().lowercase() }
        }
        return jdbc.sql(
            """
            SELECT r.*, (SELECT array_agg(p.source_id ORDER BY p.source_id) FROM repeater_provenance p
                         WHERE p.repeater_id = r.id AND p.retired_at IS NULL) AS source_ids
            FROM $POOL_REPEATERS WHERE ${where.joinToString(" AND ")}
            ORDER BY r.id
            """,
        ).params(params).query { rs, _ ->
            RepeaterCandidateRow(
                id = rs.getLong("id"),
                callsign = rs.getString("callsign"),
                name = rs.getString("name"),
                rxHz = rs.getLong("rx_hz"),
                txHz = rs.getLong("tx_hz"),
                mode = rs.getString("mode"),
                colorCode = rs.getObject("color_code")?.let { (it as Number).toInt() },
                rxTone = rs.getString("rx_tone"),
                txTone = rs.getString("tx_tone"),
                location = location(rs),
                city = rs.getString("city"),
                region = rs.getString("region"),
                country = rs.getString("country"),
                network = rs.getString("network"),
                planEdited = rs.getBoolean("plan_edited"),
                sourceIds = ids(rs),
            )
        }.list()
    }

    fun simplexCandidates(viewerId: Long, query: CandidateQuery): List<SimplexCandidateRow> {
        val where = mutableListOf("c.retired_at IS NULL", "NOT c.hidden")
        val params = mutableMapOf<String, Any>("viewer" to viewerId, "manual" to query.includeManual)
        if (query.sourceIds.isEmpty()) {
            where += "(NOT c.manual OR :manual)"
        } else {
            where += "(EXISTS (SELECT 1 FROM simplex_channel_provenance p WHERE p.simplex_channel_id = c.id " +
                "AND p.retired_at IS NULL AND p.source_id IN (:sources)) OR (c.manual AND :manual))"
            params["sources"] = query.sourceIds
        }
        return jdbc.sql(
            """
            SELECT c.*, (SELECT array_agg(p.source_id ORDER BY p.source_id) FROM simplex_channel_provenance p
                         WHERE p.simplex_channel_id = c.id AND p.retired_at IS NULL) AS source_ids
            FROM $POOL_SIMPLEX WHERE ${where.joinToString(" AND ")}
            ORDER BY c.id
            """,
        ).params(params).query { rs, _ ->
            SimplexCandidateRow(
                id = rs.getLong("id"),
                name = rs.getString("name"),
                freqHz = rs.getLong("freq_hz"),
                mode = rs.getString("mode"),
                colorCode = rs.getObject("color_code")?.let { (it as Number).toInt() },
                rxTone = rs.getString("rx_tone"),
                txTone = rs.getString("tx_tone"),
                sourceIds = ids(rs),
            )
        }.list()
    }

    fun counts(viewerId: Long): PoolCounts =
        jdbc.sql(
            """
            SELECT count(*) FILTER (WHERE r.retired_at IS NULL) AS repeaters,
                   count(*) FILTER (WHERE r.retired_at IS NULL AND r.callsign IS NULL) AS without_callsign,
                   count(*) FILTER (WHERE r.retired_at IS NOT NULL) AS retired,
                   (SELECT count(*) FROM $POOL_SIMPLEX WHERE c.retired_at IS NULL AND NOT c.hidden) AS simplex
            FROM $POOL_REPEATERS
            WHERE NOT r.hidden
            """,
        ).param("viewer", viewerId).query { rs, _ ->
            PoolCounts(rs.getLong("repeaters"), rs.getLong("without_callsign"), rs.getLong("retired"), rs.getLong("simplex"))
        }.single()

    /** Active rows in the whole pool, by table, for health and info. */
    fun counts(): Map<String, Long> =
        jdbc.sql(
            """
            SELECT (SELECT count(*) FROM repeater WHERE retired_at IS NULL) AS repeaters,
                   (SELECT count(*) FROM simplex_channel WHERE retired_at IS NULL) AS simplex,
                   (SELECT count(*) FROM talkgroup) AS talkgroups
            """,
        ).query { rs, _ ->
            mapOf("repeaters" to rs.getLong("repeaters"), "simplex" to rs.getLong("simplex"), "talkgroups" to rs.getLong("talkgroups"))
        }.single()

    private fun JdbcClient.StatementSpec.repeaterParams(f: RepeaterFields) =
        param("callsign", f.callsign).param("name", f.name).param("rx", f.rxHz).param("tx", f.txHz)
            .param("mode", f.mode).param("cc", f.colorCode).param("rxTone", f.rxTone).param("txTone", f.txTone)
            .param("lat", f.lat).param("lon", f.lon).param("city", f.city).param("region", f.region)
            .param("country", f.country).param("network", f.network).param("status", f.status)

    private fun JdbcClient.StatementSpec.simplexParams(f: SimplexFields) =
        param("name", f.name).param("freq", f.freqHz).param("mode", f.mode).param("cc", f.colorCode)
            .param("rxTone", f.rxTone).param("txTone", f.txTone)

    private fun <T> provenance(rs: ResultSet, fields: T) = Provenance(
        sourceId = rs.getLong("source_id"),
        sourceName = rs.getString("source_name"),
        priority = rs.getInt("priority"),
        nativeKey = rs.getString("native_key"),
        lastSeenAt = rs.getTimestamp("last_seen_at").toInstant(),
        retiredAt = rs.getTimestamp("retired_at")?.toInstant(),
        fields = fields,
    )

    /** The `source_names` array column; null when no source reports the row any more. */
    private fun names(rs: ResultSet): List<String> =
        (rs.getArray("source_names")?.array as Array<*>?)?.map { it.toString() }.orEmpty()

    private fun ids(rs: ResultSet): List<Long> =
        (rs.getArray("source_ids")?.array as Array<*>?)?.map { (it as Number).toLong() } ?: emptyList()

    private fun location(rs: ResultSet): GeoPoint? {
        val lat = rs.getObject("lat") as Double? ?: return null
        val lon = rs.getObject("lon") as Double? ?: return null
        return GeoPoint(lat, lon)
    }

    /** A case-insensitive substring pattern, with LIKE's wildcards in the text taken literally. */
    private fun like(text: String) = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    private companion object {
        /** Any fixed number; it only has to be the same for every merge. */
        const val MERGE_LOCK = 1_480_001L

        /** A column of [alias]'s row, or the viewer's edit of it when the edit has [field] (ADR-0022). */
        fun over(alias: String, field: String, column: String, type: String? = null): String {
            val edited = if (type == null) "e.fields->>'$field'" else "CAST(e.fields->>'$field' AS $type)"
            return "CASE WHEN jsonb_exists(e.fields, '$field') THEN $edited ELSE $alias.$column END AS $column"
        }

        /**
         * The repeaters `:viewer` may see, as `r`, with their edits laid over the merged values;
         * `hidden` and `edited` are the viewer's. Every reader of a user's pool values goes through it.
         */
        val POOL_REPEATERS = """
            (SELECT r.id, r.owner_id, r.manual, r.rx_hz, r.tx_hz, r.mode,
                    ${over("r", "callsign", "callsign")}, ${over("r", "name", "name")},
                    ${over("r", "colorCode", "color_code", "smallint")},
                    ${over("r", "rxTone", "rx_tone")}, ${over("r", "txTone", "tx_tone")},
                    ${over("r", "lat", "lat", "double precision")}, ${over("r", "lon", "lon", "double precision")},
                    ${over("r", "city", "city")}, ${over("r", "region", "region")}, ${over("r", "country", "country")},
                    ${over("r", "network", "network")}, ${over("r", "status", "status")},
                    r.retired_at, r.updated_at,
                    COALESCE(e.hidden, FALSE) AS hidden, COALESCE(e.plan_edited, FALSE) AS plan_edited,
                    NOT r.manual AND (COALESCE(e.fields, CAST('{}' AS jsonb)) <> CAST('{}' AS jsonb)
                                      OR COALESCE(e.plan_edited, FALSE)) AS edited
             FROM repeater r LEFT JOIN repeater_edit e ON e.repeater_id = r.id AND e.account_id = :viewer
             WHERE r.owner_id IS NULL OR r.owner_id = :viewer) r
        """.trimIndent()

        /**
         * The size of the plan in use for `:viewer` on repeater `r` of [POOL_REPEATERS]: their own
         * plan, or the plan of the highest-priority source that gives one (ADR-0012), as
         * [CatalogService.repeater] picks it.
         */
        val PLAN_SIZE = """
            CASE WHEN r.plan_edited
                THEN (SELECT count(*) FROM repeater_plan_edit pe WHERE pe.account_id = :viewer AND pe.repeater_id = r.id)
                ELSE (SELECT count(*) FROM talkgroup_assignment a WHERE a.repeater_id = r.id AND a.source_id =
                        (SELECT a2.source_id FROM talkgroup_assignment a2 JOIN source s ON s.id = a2.source_id
                         WHERE a2.repeater_id = r.id ORDER BY s.priority DESC, s.name LIMIT 1))
            END
        """.trimIndent()

        /** The simplex channels `:viewer` may see, as `c`, with their edits laid over the merged values. */
        val POOL_SIMPLEX = """
            (SELECT c.id, c.owner_id, c.manual, c.freq_hz, c.mode, ${over("c", "name", "name")},
                    ${over("c", "colorCode", "color_code", "smallint")},
                    ${over("c", "rxTone", "rx_tone")}, ${over("c", "txTone", "tx_tone")},
                    c.retired_at, c.updated_at,
                    COALESCE(e.hidden, FALSE) AS hidden,
                    NOT c.manual AND COALESCE(e.fields, CAST('{}' AS jsonb)) <> CAST('{}' AS jsonb) AS edited
             FROM simplex_channel c LEFT JOIN simplex_edit e ON e.simplex_channel_id = c.id AND e.account_id = :viewer
             WHERE c.owner_id IS NULL OR c.owner_id = :viewer) c
        """.trimIndent()
    }
}
