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

    /**
     * The owner's recipes for the Recipes list, by name, each with its share count, whether its
     * codeplug has edits, its latest run and its uploaded files, in one query (ADR-0048, amendment
     * for 13a), as the admin pages count across features (ADR-0036).
     */
    fun listings(ownerId: Long): List<RecipeListing> =
        jdbc.sql(
            """
            SELECT r.*, (SELECT coalesce(json_agg(json_build_array(t.target_plugin_id, t.device_profile_id) ORDER BY t.position), '[]')
                         FROM recipe_target t WHERE t.recipe_id = r.id) AS targets,
                (SELECT count(*) FROM recipe_share s WHERE s.recipe_id = r.id) AS share_count,
                EXISTS (SELECT 1 FROM recipe_codeplug_edit e WHERE e.recipe_id = r.id) AS edited,
                (SELECT coalesce(json_agg(f.target || ' ' || f.param_key), '[]') FROM recipe_file f WHERE f.recipe_id = r.id) AS files,
                lr.id AS last_run_id, lr.status AS last_run_status, lr.at AS last_run_at
            FROM recipe r
            LEFT JOIN LATERAL (SELECT g.id, g.status, coalesce(g.finished_at, g.started_at) AS at FROM generation_run g
                               WHERE g.recipe_id = r.id AND g.owner_id = r.owner_id ORDER BY g.id DESC LIMIT 1) lr ON true
            WHERE r.owner_id = :owner ORDER BY lower(r.name), r.id
            """,
        ).param("owner", ownerId).query { rs, _ ->
            RecipeListing(
                recipe = recipe(rs),
                shareCount = rs.getInt("share_count"),
                edited = rs.getBoolean("edited"),
                lastRun = rs.getObject("last_run_id")?.let {
                    RecipeLastRun((it as Number).toLong(), rs.getString("last_run_status"), rs.getTimestamp("last_run_at").toInstant())
                },
                files = json.readTree(rs.getString("files")).toList().map { it.asString() }.toSet(),
            )
        }.list()

    fun recipe(ownerId: Long, id: Long): Recipe? =
        jdbc.sql("$SELECT WHERE r.owner_id = :owner AND r.id = :id")
            .param("owner", ownerId).param("id", id).query { rs, _ -> recipe(rs) }.optional().orElse(null)

    /** Other users' recipes shared with [viewerId] (ADR-0039), by name. */
    fun sharedWith(viewerId: Long): List<SharedRecipe> =
        jdbc.sql("$SHARED WHERE rs.account_id = :viewer ORDER BY lower(r.name), r.id")
            .param("viewer", viewerId).query { rs, _ -> SharedRecipe(recipe(rs), rs.getString("owner_name")) }.list()

    /** Recipe [id] when it is shared with [viewerId]; null when it is not. */
    fun shared(viewerId: Long, id: Long): SharedRecipe? =
        jdbc.sql("$SHARED WHERE rs.account_id = :viewer AND r.id = :id")
            .param("viewer", viewerId).param("id", id)
            .query { rs, _ -> SharedRecipe(recipe(rs), rs.getString("owner_name")) }.optional().orElse(null)

    /** The usernames [recipeId] is shared with. */
    fun shares(recipeId: Long): List<String> =
        jdbc.sql("SELECT a.username FROM recipe_share rs JOIN account a ON a.id = rs.account_id WHERE rs.recipe_id = :id ORDER BY lower(a.username)")
            .param("id", recipeId).query { rs, _ -> rs.getString(1) }.list()

    fun share(recipeId: Long, accountId: Long, now: Instant) {
        jdbc.sql("INSERT INTO recipe_share (recipe_id, account_id, created_at) VALUES (:recipe, :account, :now) ON CONFLICT DO NOTHING")
            .param("recipe", recipeId).param("account", accountId).param("now", Timestamp.from(now)).update()
    }

    fun unshare(recipeId: Long, accountId: Long) {
        jdbc.sql("DELETE FROM recipe_share WHERE recipe_id = :recipe AND account_id = :account")
            .param("recipe", recipeId).param("account", accountId).update()
    }

    /** The ids of the accounts with this username, in any case; more than one makes it ambiguous. */
    fun accountIds(username: String): List<Long> =
        jdbc.sql("SELECT id FROM account WHERE lower(username) = lower(:name) ORDER BY id")
            .param("name", username.trim()).query { rs, _ -> rs.getLong(1) }.list()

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

    /** The files kept for [recipeId]'s targets, by target and key. */
    fun files(recipeId: Long): List<RecipeFile> =
        jdbc.sql("SELECT * FROM recipe_file WHERE recipe_id = :id ORDER BY target, param_key").param("id", recipeId)
            .query { rs, _ -> file(rs) }.list()

    /** Where the file for [target]'s [key] is kept, relative to the file folder; null when there is none. */
    fun filePath(recipeId: Long, target: String, key: String): String? =
        jdbc.sql("SELECT path FROM recipe_file WHERE recipe_id = :id AND target = :target AND param_key = :key")
            .param("id", recipeId).param("target", target).param("key", key).query(String::class.java).optional().orElse(null)

    /** Records [file] at [path], replacing the target's earlier file for the same key. */
    fun saveFile(recipeId: Long, file: RecipeFile, path: String) {
        jdbc.sql(
            """
            INSERT INTO recipe_file (recipe_id, target, param_key, filename, content_type, size_bytes, path, uploaded_at)
            VALUES (:id, :target, :key, :filename, :type, :size, :path, :at)
            ON CONFLICT (recipe_id, target, param_key) DO UPDATE SET filename = EXCLUDED.filename,
                content_type = EXCLUDED.content_type, size_bytes = EXCLUDED.size_bytes, path = EXCLUDED.path,
                uploaded_at = EXCLUDED.uploaded_at
            """,
        ).param("id", recipeId).param("target", file.target).param("key", file.key).param("filename", file.filename)
            .param("type", file.contentType).param("size", file.size).param("path", path)
            .param("at", Timestamp.from(file.uploadedAt)).update()
    }

    fun deleteFile(recipeId: Long, target: String, key: String) {
        jdbc.sql("DELETE FROM recipe_file WHERE recipe_id = :id AND target = :target AND param_key = :key")
            .param("id", recipeId).param("target", target).param("key", key).update()
    }

    private fun file(rs: ResultSet) = RecipeFile(
        target = rs.getString("target"),
        key = rs.getString("param_key"),
        filename = rs.getString("filename"),
        contentType = rs.getString("content_type"),
        size = rs.getLong("size_bytes"),
        uploadedAt = rs.getTimestamp("uploaded_at").toInstant(),
    )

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

        /** A recipe shared with someone, with its owner's username; filter on `rs.account_id`. */
        const val SHARED = """
            SELECT r.*, (SELECT coalesce(json_agg(json_build_array(t.target_plugin_id, t.device_profile_id) ORDER BY t.position), '[]')
                         FROM recipe_target t WHERE t.recipe_id = r.id) AS targets, a.username AS owner_name
            FROM recipe r JOIN recipe_share rs ON rs.recipe_id = r.id JOIN account a ON a.id = r.owner_id"""
    }
}
