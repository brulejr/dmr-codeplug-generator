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

import org.springframework.jdbc.core.simple.JdbcClient
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

/** SQL for sources and their runs; plain SQL for the JSONB columns, like the pool (ADR-0019). */
class IngestRepository(private val jdbc: JdbcClient, private val json: JsonMapper) {

    /** Shared sources and the viewer's own, by name. */
    fun visibleSources(viewerId: Long): List<Source> =
        jdbc.sql("SELECT * FROM source WHERE owner_id IS NULL OR owner_id = :viewer ORDER BY owner_id NULLS FIRST, lower(name)")
            .param("viewer", viewerId).query { rs, _ -> source(rs) }.list()

    fun visibleSource(viewerId: Long, id: Long): Source? =
        jdbc.sql("SELECT * FROM source WHERE id = :id AND (owner_id IS NULL OR owner_id = :viewer)")
            .param("id", id).param("viewer", viewerId).query { rs, _ -> source(rs) }.optional().orElse(null)

    fun nameTaken(ownerId: Long?, name: String): Boolean =
        jdbc.sql("SELECT count(*) FROM source WHERE owner_id IS NOT DISTINCT FROM :owner AND lower(name) = lower(:name)")
            .param("owner", ownerId).param("name", name).query(Long::class.java).single() > 0

    fun insertSource(
        pluginId: String,
        name: String,
        ownerId: Long?,
        priority: Int,
        params: Map<String, String>,
        schedule: String?,
        now: Instant,
    ): Long =
        jdbc.sql(
            """
            INSERT INTO source (plugin_id, name, owner_id, priority, params, schedule, created_at)
            VALUES (:plugin, :name, :owner, :priority, CAST(:params AS jsonb), :schedule, :now)
            RETURNING id
            """,
        ).param("plugin", pluginId).param("name", name).param("owner", ownerId).param("priority", priority)
            .param("params", json.writeValueAsString(params)).param("schedule", schedule).param("now", Timestamp.from(now))
            .query(Long::class.java).single()

    /** Any source, whoever owns it: for the scheduler, which acts for no one. */
    fun sourceById(id: Long): Source? =
        jdbc.sql("SELECT * FROM source WHERE id = :id").param("id", id).query { rs, _ -> source(rs) }.optional().orElse(null)

    /** Sources whose schedule is on. */
    fun scheduledSources(): List<Source> =
        jdbc.sql("SELECT * FROM source WHERE schedule IS NOT NULL AND enabled ORDER BY id").query { rs, _ -> source(rs) }.list()

    fun updateSchedule(id: Long, schedule: String?, enabled: Boolean) {
        jdbc.sql("UPDATE source SET schedule = :schedule, enabled = :enabled WHERE id = :id")
            .param("schedule", schedule).param("enabled", enabled).param("id", id).update()
    }

    /** Names of shared sources whose latest scheduled run failed. */
    fun sharedWithFailedScheduledRun(): List<String> =
        jdbc.sql(
            """
            SELECT s.name FROM source s
            JOIN LATERAL (SELECT status FROM source_run r WHERE r.source_id = s.id AND r.trigger = 'SCHEDULE'
                          ORDER BY r.id DESC LIMIT 1) last ON TRUE
            WHERE s.owner_id IS NULL AND last.status = 'FAILED'
            ORDER BY lower(s.name)
            """,
        ).query { rs, _ -> rs.getString("name") }.list()

    fun updateParams(id: Long, params: Map<String, String>) {
        jdbc.sql("UPDATE source SET params = CAST(:params AS jsonb) WHERE id = :id")
            .param("params", json.writeValueAsString(params)).param("id", id).update()
    }

    fun deleteSource(id: Long) {
        jdbc.sql("DELETE FROM source WHERE id = :id").param("id", id).update()
    }

    fun countSources(): Long = jdbc.sql("SELECT count(*) FROM source").query(Long::class.java).single()

    fun insertRun(sourceId: Long, trigger: RunTrigger, startedBy: Long?, uploadName: String?, now: Instant): Long =
        jdbc.sql(
            """
            INSERT INTO source_run (source_id, trigger, status, started_by, started_at, upload_name)
            VALUES (:source, :trigger, 'RUNNING', :by, :now, :upload) RETURNING id
            """,
        ).param("source", sourceId).param("trigger", trigger.name).param("by", startedBy)
            .param("now", Timestamp.from(now)).param("upload", uploadName).query(Long::class.java).single()

    fun setUploadPath(runId: Long, path: String) {
        jdbc.sql("UPDATE source_run SET upload_path = :path WHERE id = :id").param("path", path).param("id", runId).update()
    }

    fun finishRun(runId: Long, status: RunStatus, counts: Map<String, Int>, warnings: List<RunWarning>, error: String?, now: Instant) {
        jdbc.sql(
            """
            UPDATE source_run SET status = :status, finished_at = :now, counts = CAST(:counts AS jsonb),
                warnings = CAST(:warnings AS jsonb), error = :error
            WHERE id = :id
            """,
        ).param("status", status.name).param("now", Timestamp.from(now)).param("counts", json.writeValueAsString(counts))
            .param("warnings", json.writeValueAsString(warnings)).param("error", error?.take(2000)).param("id", runId).update()
    }

    /** Runs a restart cut short: still RUNNING with nothing running them. */
    fun failRunning(message: String, now: Instant): Int =
        jdbc.sql("UPDATE source_run SET status = 'FAILED', finished_at = :now, error = :error WHERE status = 'RUNNING'")
            .param("now", Timestamp.from(now)).param("error", message).update()

    fun run(id: Long): SourceRun = jdbc.sql("$RUNS WHERE r.id = :id").param("id", id).query { rs, _ -> run(rs) }.single()

    fun runs(sourceId: Long, limit: Int): List<SourceRun> =
        jdbc.sql("$RUNS WHERE r.source_id = :source ORDER BY r.id DESC LIMIT :limit")
            .param("source", sourceId).param("limit", limit).query { rs, _ -> run(rs) }.list()

    /** Each source's latest run. */
    fun lastRuns(sourceIds: Collection<Long>): Map<Long, SourceRun> {
        if (sourceIds.isEmpty()) return emptyMap()
        return jdbc.sql(
            "SELECT DISTINCT ON (r.source_id) r.*, a.username AS started_by_name FROM source_run r " +
                "LEFT JOIN account a ON a.id = r.started_by WHERE r.source_id IN (:ids) ORDER BY r.source_id, r.id DESC",
        )
            .param("ids", sourceIds).query { rs, _ -> run(rs) }.list().associateBy { it.sourceId }
    }

    fun lastSuccess(sourceId: Long): Instant? =
        jdbc.sql("SELECT max(finished_at) FROM source_run WHERE source_id = :source AND status = 'SUCCEEDED'")
            .param("source", sourceId).query { rs, _ -> rs.getTimestamp(1)?.toInstant() }.optional().orElse(null)

    /** How many runs ended in each status since [since]. */
    fun statusCounts(since: Instant): Map<String, Long> =
        jdbc.sql("SELECT status, count(*) AS n FROM source_run WHERE started_at >= :since GROUP BY status")
            .param("since", Timestamp.from(since)).query { rs, _ -> rs.getString("status") to rs.getLong("n") }.list().toMap()

    private fun source(rs: ResultSet) = Source(
        id = rs.getLong("id"),
        pluginId = rs.getString("plugin_id"),
        name = rs.getString("name"),
        ownerId = rs.getObject("owner_id")?.let { (it as Number).toLong() },
        params = json.readValue(rs.getString("params"), STRING_MAP),
        schedule = rs.getString("schedule"),
        priority = rs.getInt("priority"),
        enabled = rs.getBoolean("enabled"),
        createdAt = rs.getTimestamp("created_at").toInstant(),
    )

    private fun run(rs: ResultSet) = SourceRun(
        id = rs.getLong("id"),
        sourceId = rs.getLong("source_id"),
        trigger = RunTrigger.valueOf(rs.getString("trigger")),
        startedByName = rs.getString("started_by_name"),
        status = RunStatus.valueOf(rs.getString("status")),
        startedAt = rs.getTimestamp("started_at").toInstant(),
        finishedAt = rs.getTimestamp("finished_at")?.toInstant(),
        counts = json.readValue(rs.getString("counts"), INT_MAP),
        warnings = json.readValue(rs.getString("warnings"), WARNINGS),
        error = rs.getString("error"),
        uploadName = rs.getString("upload_name"),
    )

    private companion object {
        const val RUNS = "SELECT r.*, a.username AS started_by_name FROM source_run r LEFT JOIN account a ON a.id = r.started_by"
        val STRING_MAP = object : TypeReference<Map<String, String>>() {}
        val INT_MAP = object : TypeReference<Map<String, Int>>() {}
        val WARNINGS = object : TypeReference<List<RunWarning>>() {}
    }
}
