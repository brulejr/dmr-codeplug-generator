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
        jdbc.sql("SELECT * FROM recipe WHERE owner_id = :owner ORDER BY lower(name), id")
            .param("owner", ownerId).query { rs, _ -> recipe(rs) }.list()

    fun recipe(ownerId: Long, id: Long): Recipe? =
        jdbc.sql("SELECT * FROM recipe WHERE owner_id = :owner AND id = :id")
            .param("owner", ownerId).param("id", id).query { rs, _ -> recipe(rs) }.optional().orElse(null)

    fun nameTaken(ownerId: Long, name: String, exceptId: Long?): Boolean =
        jdbc.sql("SELECT count(*) FROM recipe WHERE owner_id = :owner AND lower(name) = lower(:name) AND id <> :except")
            .param("owner", ownerId).param("name", name).param("except", exceptId ?: -1L)
            .query(Long::class.java).single() > 0

    fun count(ownerId: Long): Long =
        jdbc.sql("SELECT count(*) FROM recipe WHERE owner_id = :owner").param("owner", ownerId).query(Long::class.java).single()

    fun count(): Long = jdbc.sql("SELECT count(*) FROM recipe").query(Long::class.java).single()

    fun insert(ownerId: Long, name: String, targetPluginId: String, deviceProfileId: String, spec: RecipeSpec, now: Instant): Long =
        jdbc.sql(
            """
            INSERT INTO recipe (owner_id, name, target_plugin_id, device_profile_id, spec, spec_version, created_at, updated_at)
            VALUES (:owner, :name, :target, :profile, CAST(:spec AS jsonb), :version, :now, :now) RETURNING id
            """,
        ).param("owner", ownerId).param("name", name).param("target", targetPluginId).param("profile", deviceProfileId)
            .param("spec", json.writeValueAsString(spec)).param("version", RecipeSpec.VERSION).param("now", Timestamp.from(now))
            .query(Long::class.java).single()

    fun update(id: Long, name: String, targetPluginId: String, deviceProfileId: String, spec: RecipeSpec, now: Instant) {
        jdbc.sql(
            """
            UPDATE recipe SET name = :name, target_plugin_id = :target, device_profile_id = :profile,
                   spec = CAST(:spec AS jsonb), spec_version = :version, updated_at = :now
            WHERE id = :id
            """,
        ).param("id", id).param("name", name).param("target", targetPluginId).param("profile", deviceProfileId)
            .param("spec", json.writeValueAsString(spec)).param("version", RecipeSpec.VERSION).param("now", Timestamp.from(now))
            .update()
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
        targetPluginId = rs.getString("target_plugin_id"),
        deviceProfileId = rs.getString("device_profile_id"),
        spec = spec(rs.getString("spec"), rs.getInt("spec_version")),
        specVersion = rs.getInt("spec_version"),
        createdAt = rs.getTimestamp("created_at").toInstant(),
        updatedAt = rs.getTimestamp("updated_at").toInstant(),
    )
}
