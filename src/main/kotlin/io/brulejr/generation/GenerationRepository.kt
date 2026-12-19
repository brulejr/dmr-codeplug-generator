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

import io.brulejr.recipe.RecipeTarget
import org.springframework.jdbc.core.simple.JdbcClient
import tools.jackson.databind.json.JsonMapper
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

class GenerationRepository(private val jdbc: JdbcClient, private val json: JsonMapper) {

    fun insert(recipeId: Long, ownerId: Long, recipeName: String, target: RecipeTarget, snapshot: Any, now: Instant): Long =
        jdbc.sql(
            """
            INSERT INTO generation_run (recipe_id, owner_id, recipe_name, target_plugin_id, device_profile_id, status, started_at, recipe_snapshot)
            VALUES (:recipe, :owner, :name, :plugin, :profile, 'QUEUED', :now, CAST(:snapshot AS jsonb)) RETURNING id
            """,
        ).param("recipe", recipeId).param("owner", ownerId).param("name", recipeName)
            .param("plugin", target.targetPluginId).param("profile", target.deviceProfileId)
            .param("now", Timestamp.from(now)).param("snapshot", json.writeValueAsString(snapshot))
            .query(Long::class.java).single()

    fun markRunning(id: Long) {
        jdbc.sql("UPDATE generation_run SET status = 'RUNNING' WHERE id = :id").param("id", id).update()
    }

    fun succeed(id: Long, artifactPath: String, counts: Map<String, Int>, now: Instant) {
        jdbc.sql(
            """
            UPDATE generation_run SET status = 'SUCCEEDED', finished_at = :now, artifact_path = :path,
                   report_counts = CAST(:counts AS jsonb)
            WHERE id = :id
            """,
        ).param("id", id).param("now", Timestamp.from(now)).param("path", artifactPath)
            .param("counts", json.writeValueAsString(counts)).update()
    }

    /** Marks the run failed with [error], and the report [counts] of a refused run (ADR-0052). */
    fun fail(id: Long, error: String, now: Instant, counts: Map<String, Int>? = null) {
        jdbc.sql(
            "UPDATE generation_run SET status = 'FAILED', finished_at = :now, error = :error, " +
                "report_counts = COALESCE(CAST(:counts AS jsonb), report_counts) WHERE id = :id",
        ).param("id", id).param("now", Timestamp.from(now)).param("error", error.take(2000))
            .param("counts", counts?.let(json::writeValueAsString)).update()
    }

    /** The ids of runs that failed before [cutoff], whose kept reports can go. */
    fun failedBefore(cutoff: Instant): List<Long> =
        jdbc.sql("SELECT id FROM generation_run WHERE status = 'FAILED' AND finished_at < :cutoff")
            .param("cutoff", Timestamp.from(cutoff)).query { rs, _ -> rs.getLong("id") }.list()

    /** Runs a restart cut short; returns how many. */
    fun failUnfinished(error: String, now: Instant): Int =
        jdbc.sql(
            "UPDATE generation_run SET status = 'FAILED', finished_at = :now, error = :error WHERE status IN ('QUEUED', 'RUNNING')",
        ).param("now", Timestamp.from(now)).param("error", error).update()

    fun run(ownerId: Long, id: Long): GenerationRun? =
        jdbc.sql("SELECT * FROM generation_run WHERE owner_id = :owner AND id = :id")
            .param("owner", ownerId).param("id", id).query { rs, _ -> run(rs) }.optional().orElse(null)

    fun runs(ownerId: Long, limit: Int): List<GenerationRun> =
        jdbc.sql("SELECT * FROM generation_run WHERE owner_id = :owner ORDER BY id DESC LIMIT :limit")
            .param("owner", ownerId).param("limit", limit).query { rs, _ -> run(rs) }.list()

    fun runsOf(ownerId: Long, recipeId: Long, limit: Int): List<GenerationRun> =
        jdbc.sql("SELECT * FROM generation_run WHERE owner_id = :owner AND recipe_id = :recipe ORDER BY id DESC LIMIT :limit")
            .param("owner", ownerId).param("recipe", recipeId).param("limit", limit).query { rs, _ -> run(rs) }.list()

    /** Succeeded runs that finished before [cutoff], whose artifacts are due for removal. */
    fun expiring(cutoff: Instant): List<GenerationRun> =
        jdbc.sql("SELECT * FROM generation_run WHERE status = 'SUCCEEDED' AND finished_at < :cutoff ORDER BY id")
            .param("cutoff", Timestamp.from(cutoff)).query { rs, _ -> run(rs) }.list()

    /** Deletes the owner's run, unless it is queued or running. */
    fun delete(ownerId: Long, id: Long): Boolean =
        jdbc.sql("DELETE FROM generation_run WHERE id = :id AND owner_id = :owner AND status NOT IN ('QUEUED', 'RUNNING')")
            .param("id", id).param("owner", ownerId).update() > 0

    fun expire(id: Long) {
        jdbc.sql("UPDATE generation_run SET status = 'EXPIRED', artifact_path = NULL WHERE id = :id").param("id", id).update()
    }

    fun statusCounts(since: Instant): Map<String, Long> =
        jdbc.sql("SELECT status, count(*) AS n FROM generation_run WHERE started_at >= :since GROUP BY status ORDER BY status")
            .param("since", Timestamp.from(since))
            .query { rs, _ -> rs.getString("status") to rs.getLong("n") }.list().toMap()

    /** JSONB keeps no key order, so the counts come back in a fixed one. */
    private fun ordered(counts: Map<String, Int>): Map<String, Int> =
        counts.entries.sortedWith(compareBy({ COUNT_ORDER.indexOf(it.key).let { i -> if (i < 0) COUNT_ORDER.size else i } }, { it.key }))
            .associate { it.key to it.value }

    private fun run(rs: ResultSet) = GenerationRun(
        id = rs.getLong("id"),
        recipeId = rs.getObject("recipe_id")?.let { (it as Number).toLong() },
        ownerId = rs.getLong("owner_id"),
        recipeName = rs.getString("recipe_name"),
        targetPluginId = rs.getString("target_plugin_id"),
        deviceProfileId = rs.getString("device_profile_id"),
        status = GenerationStatus.valueOf(rs.getString("status")),
        startedAt = rs.getTimestamp("started_at").toInstant(),
        finishedAt = rs.getTimestamp("finished_at")?.toInstant(),
        artifactPath = rs.getString("artifact_path"),
        counts = ordered(json.readTree(rs.getString("report_counts")).properties().associate { (key, value) -> key to value.asInt() }),
        error = rs.getString("error"),
    )

    private companion object {
        val COUNT_ORDER = listOf("repeaters", "simplex", "channels", "zones", "talkgroups", "rxGroupLists", "scanLists", "warnings", "errors")
    }
}
