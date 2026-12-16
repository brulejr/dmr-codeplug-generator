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

import io.brulejr.pluginapi.candidate.CandidateTalkgroup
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

    /**
     * Every source's record of a repeater, with the source's name and priority; with [viewerId],
     * only the sources that viewer may see (ADR-0038).
     */
    fun repeaterProvenance(repeaterId: Long, viewerId: Long? = null): List<Provenance<RepeaterFields>> =
        jdbc.sql(
            """
            SELECT p.*, s.name AS source_name, s.priority FROM repeater_provenance p JOIN source s ON s.id = p.source_id
            WHERE p.repeater_id = :id AND (CAST(:viewer AS BIGINT) IS NULL OR ${visibleSource("s")})
            ORDER BY s.priority DESC, p.last_seen_at DESC
            """,
        ).param("id", repeaterId).param("viewer", viewerId)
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

    /** Every source's record of a simplex channel; with [viewerId], only the sources that viewer may see. */
    fun simplexProvenance(channelId: Long, viewerId: Long? = null): List<Provenance<SimplexFields>> =
        jdbc.sql(
            """
            SELECT p.*, s.name AS source_name, s.priority FROM simplex_channel_provenance p JOIN source s ON s.id = p.source_id
            WHERE p.simplex_channel_id = :id AND (CAST(:viewer AS BIGINT) IS NULL OR ${visibleSource("s")})
            ORDER BY s.priority DESC, p.last_seen_at DESC
            """,
        ).param("id", channelId).param("viewer", viewerId)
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

    /** The talkgroup [viewerId] can see on [network] (ignoring case) with [number], their own first; null for none. */
    fun visibleTalkgroup(viewerId: Long, network: String, number: Int): CandidateTalkgroup? =
        jdbc.sql(
            """
            SELECT network, number, name FROM talkgroup WHERE lower(network) = lower(:network) AND number = :number
              AND (owner_id IS NULL OR owner_id = :viewer)
            ORDER BY owner_id NULLS LAST LIMIT 1
            """,
        ).param("network", network).param("number", number).param("viewer", viewerId)
            .query { rs, _ -> CandidateTalkgroup(rs.getString("network"), rs.getInt("number"), rs.getString("name")) }
            .optional().orElse(null)

    /** The networks of the talkgroups [viewerId] can see, sorted. */
    fun talkgroupNetworks(viewerId: Long): List<String> =
        jdbc.sql("SELECT DISTINCT network FROM talkgroup WHERE owner_id IS NULL OR owner_id = :viewer ORDER BY network")
            .param("viewer", viewerId).query(String::class.java).list().filterNotNull()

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

    /** Every source's talkgroup plan for a repeater; with [viewerId], only the sources that viewer may see. */
    fun plans(repeaterId: Long, viewerId: Long? = null): List<PlanEntry> =
        jdbc.sql(
            """
            SELECT s.name AS source_name, s.priority, a.timeslot, t.network, t.number, t.name, a.kind, t.id AS talkgroup_id
            FROM talkgroup_assignment a JOIN talkgroup t ON t.id = a.talkgroup_id JOIN source s ON s.id = a.source_id
            WHERE a.repeater_id = :id AND (CAST(:viewer AS BIGINT) IS NULL OR ${visibleSource("s")})
            ORDER BY s.priority DESC, s.name, a.timeslot, t.number
            """,
        ).param("id", repeaterId).param("viewer", viewerId)
            .query { rs, _ ->
                PlanEntry(
                    rs.getString("source_name"), rs.getInt("priority"), rs.getInt("timeslot"), rs.getString("network"),
                    rs.getInt("number"), rs.getString("name"), rs.getString("kind"), rs.getLong("talkgroup_id"),
                )
            }
            .list()

    /**
     * The sources' talkgroup plans of many repeaters at once, as [plans] gives each, by repeater id;
     * read in chunks, so selecting a large pool costs a few queries rather than one per repeater.
     */
    fun plans(repeaterIds: Collection<Long>, viewerId: Long): Map<Long, List<PlanEntry>> =
        repeaterIds.distinct().chunked(ID_CHUNK).flatMap { ids ->
            jdbc.sql(
                """
                SELECT a.repeater_id, s.name AS source_name, s.priority, a.timeslot, t.network, t.number, t.name, a.kind, t.id AS talkgroup_id
                FROM talkgroup_assignment a JOIN talkgroup t ON t.id = a.talkgroup_id JOIN source s ON s.id = a.source_id
                WHERE a.repeater_id IN (:ids) AND ${visibleSource("s")}
                ORDER BY a.repeater_id, s.priority DESC, s.name, a.timeslot, t.number
                """,
            ).param("ids", ids).param("viewer", viewerId)
                .query { rs, _ ->
                    rs.getLong("repeater_id") to PlanEntry(
                        rs.getString("source_name"), rs.getInt("priority"), rs.getInt("timeslot"), rs.getString("network"),
                        rs.getInt("number"), rs.getString("name"), rs.getString("kind"), rs.getLong("talkgroup_id"),
                    )
                }
                .list()
        }.groupBy({ it.first }, { it.second })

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
            SELECT r.*, (SELECT count(*) FROM repeater_provenance p JOIN source s ON s.id = p.source_id
                         WHERE p.repeater_id = r.id AND p.retired_at IS NULL AND ${visibleSource("s")}) AS sources,
                   (SELECT array_agg(s.name ORDER BY s.priority DESC, s.name) FROM repeater_provenance p JOIN source s ON s.id = p.source_id
                    WHERE p.repeater_id = r.id AND p.retired_at IS NULL AND ${visibleSource("s")}) AS source_names,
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
        jdbc.sql("SELECT * FROM $VISIBLE_REPEATERS WHERE b.id = :id")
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
            SELECT c.*, (SELECT count(*) FROM simplex_channel_provenance p JOIN source s ON s.id = p.source_id
                         WHERE p.simplex_channel_id = c.id AND p.retired_at IS NULL AND ${visibleSource("s")}) AS sources,
                   (SELECT array_agg(s.name ORDER BY s.priority DESC, s.name) FROM simplex_channel_provenance p JOIN source s ON s.id = p.source_id
                    WHERE p.simplex_channel_id = c.id AND p.retired_at IS NULL AND ${visibleSource("s")}) AS source_names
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
        jdbc.sql("SELECT * FROM $VISIBLE_SIMPLEX WHERE b.id = :id")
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
            SELECT r.*, (SELECT array_agg(p.source_id ORDER BY p.source_id) FROM repeater_provenance p JOIN source s ON s.id = p.source_id
                         WHERE p.repeater_id = r.id AND p.retired_at IS NULL AND ${visibleSource("s")}) AS source_ids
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
            SELECT c.*, (SELECT array_agg(p.source_id ORDER BY p.source_id) FROM simplex_channel_provenance p JOIN source s ON s.id = p.source_id
                         WHERE p.simplex_channel_id = c.id AND p.retired_at IS NULL AND ${visibleSource("s")}) AS source_ids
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

        /** How many ids one batched read binds, well within PostgreSQL's 65,535 parameters. */
        const val ID_CHUNK = 5_000

        /**
         * Whether the viewer `:viewer` may see source [alias] (ADR-0038): a shared feed, one of their
         * own, or a private source its owner shared with them.
         */
        fun visibleSource(alias: String): String =
            "($alias.owner_id IS NULL OR $alias.owner_id = :viewer OR EXISTS " +
                "(SELECT 1 FROM source_share ss WHERE ss.source_id = $alias.id AND ss.account_id = :viewer))"

        /**
         * For a private row of someone else's, the record of the highest-priority source they shared
         * with `:viewer`, as `sp.fields`; null for every other row (ADR-0038).
         */
        private fun sharedRecord(provenance: String, rowColumn: String, alias: String) = """
            LEFT JOIN LATERAL (SELECT p.fields FROM $provenance p JOIN source s ON s.id = p.source_id
                               JOIN source_share ss ON ss.source_id = s.id AND ss.account_id = :viewer
                               WHERE p.$rowColumn = $alias.id AND p.retired_at IS NULL
                                 AND $alias.owner_id IS NOT NULL AND $alias.owner_id <> :viewer
                               ORDER BY s.priority DESC, p.last_seen_at DESC LIMIT 1) sp ON TRUE
        """.trimIndent()

        /** [alias]'s column, or the shared source's own value of it on a row shared with the viewer. */
        private fun base(alias: String, field: String, column: String, type: String? = null): String {
            val shared = if (type == null) "sp.fields->>'$field'" else "CAST(sp.fields->>'$field' AS $type)"
            return "CASE WHEN sp.fields IS NOT NULL THEN $shared ELSE $alias.$column END AS $column"
        }

        /** A column of [alias]'s row, or the viewer's edit of it when the edit has [field] (ADR-0022). */
        fun over(alias: String, field: String, column: String, type: String? = null): String {
            val edited = if (type == null) "e.fields->>'$field'" else "CAST(e.fields->>'$field' AS $type)"
            return "CASE WHEN jsonb_exists(e.fields, '$field') THEN $edited ELSE $alias.$column END AS $column"
        }

        /**
         * The repeaters `:viewer` may see, as `b`, without their edits: shared rows, their own, and
         * private rows of a source shared with them, with that source's own values (ADR-0038).
         */
        val VISIBLE_REPEATERS = """
            (SELECT r.id, r.owner_id, r.manual, r.rx_hz, r.tx_hz, r.mode,
                    ${base("r", "callsign", "callsign")}, ${base("r", "name", "name")},
                    ${base("r", "colorCode", "color_code", "smallint")},
                    ${base("r", "rxTone", "rx_tone")}, ${base("r", "txTone", "tx_tone")},
                    ${base("r", "lat", "lat", "double precision")}, ${base("r", "lon", "lon", "double precision")},
                    ${base("r", "city", "city")}, ${base("r", "region", "region")}, ${base("r", "country", "country")},
                    ${base("r", "network", "network")}, ${base("r", "status", "status")},
                    r.retired_at, r.updated_at
             FROM repeater r
             ${sharedRecord("repeater_provenance", "repeater_id", "r")}
             WHERE r.owner_id IS NULL OR r.owner_id = :viewer OR sp.fields IS NOT NULL) b
        """.trimIndent()

        /**
         * The repeaters `:viewer` may see, as `r`, with their edits laid over the merged values;
         * `hidden` and `edited` are the viewer's. Every reader of a user's pool values goes through it.
         */
        val POOL_REPEATERS = """
            (SELECT b.id, b.owner_id, b.manual, b.rx_hz, b.tx_hz, b.mode,
                    ${over("b", "callsign", "callsign")}, ${over("b", "name", "name")},
                    ${over("b", "colorCode", "color_code", "smallint")},
                    ${over("b", "rxTone", "rx_tone")}, ${over("b", "txTone", "tx_tone")},
                    ${over("b", "lat", "lat", "double precision")}, ${over("b", "lon", "lon", "double precision")},
                    ${over("b", "city", "city")}, ${over("b", "region", "region")}, ${over("b", "country", "country")},
                    ${over("b", "network", "network")}, ${over("b", "status", "status")},
                    b.retired_at, b.updated_at,
                    COALESCE(e.hidden, FALSE) AS hidden, COALESCE(e.plan_edited, FALSE) AS plan_edited,
                    NOT b.manual AND (COALESCE(e.fields, CAST('{}' AS jsonb)) <> CAST('{}' AS jsonb)
                                      OR COALESCE(e.plan_edited, FALSE)) AS edited
             FROM $VISIBLE_REPEATERS LEFT JOIN repeater_edit e ON e.repeater_id = b.id AND e.account_id = :viewer) r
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
                         WHERE a2.repeater_id = r.id AND ${visibleSource("s")} ORDER BY s.priority DESC, s.name LIMIT 1))
            END
        """.trimIndent()

        /** The simplex channels `:viewer` may see, as `b`, without their edits (see [VISIBLE_REPEATERS]). */
        val VISIBLE_SIMPLEX = """
            (SELECT c.id, c.owner_id, c.manual, c.freq_hz, c.mode, ${base("c", "name", "name")},
                    ${base("c", "colorCode", "color_code", "smallint")},
                    ${base("c", "rxTone", "rx_tone")}, ${base("c", "txTone", "tx_tone")},
                    c.retired_at, c.updated_at
             FROM simplex_channel c
             ${sharedRecord("simplex_channel_provenance", "simplex_channel_id", "c")}
             WHERE c.owner_id IS NULL OR c.owner_id = :viewer OR sp.fields IS NOT NULL) b
        """.trimIndent()

        /** The simplex channels `:viewer` may see, as `c`, with their edits laid over the merged values. */
        val POOL_SIMPLEX = """
            (SELECT b.id, b.owner_id, b.manual, b.freq_hz, b.mode, ${over("b", "name", "name")},
                    ${over("b", "colorCode", "color_code", "smallint")},
                    ${over("b", "rxTone", "rx_tone")}, ${over("b", "txTone", "tx_tone")},
                    b.retired_at, b.updated_at,
                    COALESCE(e.hidden, FALSE) AS hidden,
                    NOT b.manual AND COALESCE(e.fields, CAST('{}' AS jsonb)) <> CAST('{}' AS jsonb) AS edited
             FROM $VISIBLE_SIMPLEX LEFT JOIN simplex_edit e ON e.simplex_channel_id = b.id AND e.account_id = :viewer) c
        """.trimIndent()
    }
}
