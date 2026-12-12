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

package io.brulejr.recipe

import org.springframework.jdbc.core.simple.JdbcClient
import tools.jackson.databind.json.JsonMapper
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

class RecipeRepository(private val jdbc: JdbcClient, private val json: JsonMapper) {

    fun recipes(ownerId: Long): List<Recipe> =
        jdbc.sql("$SELECT WHERE r.owner_id = :owner ORDER BY lower(r.name), r.id")
            .param("owner", ownerId).query { rs, _ -> recipe(rs) }.list()

    fun recipe(ownerId: Long, id: Long): Recipe? =
        jdbc.sql("$SELECT WHERE r.owner_id = :owner AND r.id = :id")
            .param("owner", ownerId).param("id", id).query { rs, _ -> recipe(rs) }.optional().orElse(null)

    fun nameTaken(ownerId: Long, name: String, exceptId: Long?): Boolean =
        jdbc.sql("SELECT count(*) FROM recipe WHERE owner_id = :owner AND lower(name) = lower(:name) AND id <> :except")
            .param("owner", ownerId).param("name", name).param("except", exceptId ?: -1L)
            .query(Long::class.java).single() > 0

    fun count(ownerId: Long): Long =
        jdbc.sql("SELECT count(*) FROM recipe WHERE owner_id = :owner").param("owner", ownerId).query(Long::class.java).single()

    fun count(): Long = jdbc.sql("SELECT count(*) FROM recipe").query(Long::class.java).single()

    /** Expects the caller's transaction, as it writes the recipe and its targets. */
    fun insert(ownerId: Long, name: String, targets: List<RecipeTarget>, spec: RecipeSpec, now: Instant): Long {
        val id = jdbc.sql(
            """
            INSERT INTO recipe (owner_id, name, spec, spec_version, created_at, updated_at)
            VALUES (:owner, :name, CAST(:spec AS jsonb), :version, :now, :now) RETURNING id
            """,
        ).param("owner", ownerId).param("name", name)
            .param("spec", json.writeValueAsString(spec)).param("version", RecipeSpec.VERSION).param("now", Timestamp.from(now))
            .query(Long::class.java).single()
        saveTargets(id, targets)
        return id
    }

    /** Expects the caller's transaction, as it writes the recipe and its targets. */
    fun update(id: Long, name: String, targets: List<RecipeTarget>, spec: RecipeSpec, now: Instant) {
        jdbc.sql(
            """
            UPDATE recipe SET name = :name, spec = CAST(:spec AS jsonb), spec_version = :version, updated_at = :now
            WHERE id = :id
            """,
        ).param("id", id).param("name", name)
            .param("spec", json.writeValueAsString(spec)).param("version", RecipeSpec.VERSION).param("now", Timestamp.from(now))
            .update()
        saveTargets(id, targets)
    }

    /** Replaces only the spec, as the Transforms card does; the name and targets stay. */
    fun updateSpec(id: Long, spec: RecipeSpec, now: Instant) {
        jdbc.sql("UPDATE recipe SET spec = CAST(:spec AS jsonb), spec_version = :version, updated_at = :now WHERE id = :id")
            .param("id", id).param("spec", json.writeValueAsString(spec)).param("version", RecipeSpec.VERSION)
            .param("now", Timestamp.from(now)).update()
    }

    private fun saveTargets(recipeId: Long, targets: List<RecipeTarget>) {
        jdbc.sql("DELETE FROM recipe_target WHERE recipe_id = :id").param("id", recipeId).update()
        targets.forEachIndexed { position, target ->
            jdbc.sql(
                """
                INSERT INTO recipe_target (recipe_id, position, target_plugin_id, device_profile_id)
                VALUES (:id, :position, :plugin, :profile)
                """,
            ).param("id", recipeId).param("position", position).param("plugin", target.targetPluginId)
                .param("profile", target.deviceProfileId).update()
        }
    }

    fun delete(id: Long) {
        jdbc.sql("DELETE FROM recipe WHERE id = :id").param("id", id).update()
    }

    /** Version 1 is the only one so far; later versions migrate older specs here (ADR-0009). */
    private fun spec(text: String, version: Int): RecipeSpec {
        check(version == RecipeSpec.VERSION) { "recipe spec version $version is not known" }
        return json.readValue(text, RecipeSpec::class.java)
    }

    private fun recipe(rs: ResultSet) = Recipe(
        id = rs.getLong("id"),
        ownerId = rs.getLong("owner_id"),
        name = rs.getString("name"),
        targets = json.readTree(rs.getString("targets")).toList().map { RecipeTarget(it[0].asString(), it[1].asString()) },
        spec = spec(rs.getString("spec"), rs.getInt("spec_version")),
        specVersion = rs.getInt("spec_version"),
        createdAt = rs.getTimestamp("created_at").toInstant(),
        updatedAt = rs.getTimestamp("updated_at").toInstant(),
    )

    private companion object {
        /** A recipe with its targets in order, as a JSON array of `[plugin, profile]` pairs. */
        const val SELECT = """
            SELECT r.*, (SELECT coalesce(json_agg(json_build_array(t.target_plugin_id, t.device_profile_id) ORDER BY t.position), '[]')
                         FROM recipe_target t WHERE t.recipe_id = r.id) AS targets
            FROM recipe r"""
    }
}
