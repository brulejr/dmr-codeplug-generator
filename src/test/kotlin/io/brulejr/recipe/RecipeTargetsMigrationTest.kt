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

import io.brulejr.TestcontainersConfiguration
import io.kotest.matchers.collections.shouldContainExactly
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import java.util.UUID
import javax.sql.DataSource

/**
 * Step 3f: V8 moves each recipe's target into `recipe_target` and gives every run its target.
 * It runs in a schema of its own, migrated to V7 first, so the application's schema is untouched.
 */
@SpringBootTest
@Import(TestcontainersConfiguration::class)
class RecipeTargetsMigrationTest(
    @Autowired private val dataSource: DataSource,
    @Autowired private val jdbc: JdbcClient,
) {

    private fun flyway(schema: String, target: MigrationVersion): Flyway =
        Flyway.configure().dataSource(dataSource).schemas(schema).createSchemas(true)
            .locations("classpath:db/migration").target(target).load()

    @Test
    fun `the migration keeps every recipe's target and every run's device`() {
        val schema = "v8_" + UUID.randomUUID().toString().replace("-", "").take(12)
        try {
            flyway(schema, MigrationVersion.fromVersion("7")).migrate()
            val owner = jdbc.sql(
                """INSERT INTO $schema.account (oidc_issuer, oidc_subject, username, created_at, last_login_at)
                   VALUES ('test', 'made-up', 'made-up', now(), now()) RETURNING id""",
            ).query(Long::class.java).single()
            fun recipe(name: String, plugin: String, profile: String): Long = jdbc.sql(
                """INSERT INTO $schema.recipe (owner_id, name, target_plugin_id, device_profile_id, spec, spec_version, created_at, updated_at)
                   VALUES (:o, :name, :plugin, :profile, '{}'::jsonb, 1, now(), now()) RETURNING id""",
            ).param("o", owner).param("name", name).param("plugin", plugin).param("profile", profile).query(Long::class.java).single()
            val generic = recipe("Generic", "target-qdmr", "qdmr-generic")
            val radio = recipe("Radio", "target-qdmr", "dm32uv")
            jdbc.sql(
                """INSERT INTO $schema.generation_run (recipe_id, owner_id, recipe_name, status, started_at, recipe_snapshot)
                   VALUES (:r, :o, 'Radio', 'SUCCEEDED', now(), '{"targetPluginId": "target-qdmr", "deviceProfileId": "dm32uv"}'::jsonb)""",
            ).param("r", radio).param("o", owner).update()
            // A run whose recipe was deleted keeps its snapshot, and so its device.
            jdbc.sql(
                """INSERT INTO $schema.generation_run (recipe_id, owner_id, recipe_name, status, started_at, recipe_snapshot)
                   VALUES (NULL, :o, 'Gone', 'EXPIRED', now(), '{"targetPluginId": "target-qdmr", "deviceProfileId": "qdmr-generic"}'::jsonb)""",
            ).param("o", owner).update()

            flyway(schema, MigrationVersion.LATEST).migrate()

            jdbc.sql("SELECT recipe_id, position, target_plugin_id, device_profile_id FROM $schema.recipe_target ORDER BY recipe_id")
                .query { rs, _ -> listOf(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4)) }.list() shouldContainExactly listOf(
                listOf(generic, 0, "target-qdmr", "qdmr-generic"),
                listOf(radio, 0, "target-qdmr", "dm32uv"),
            )
            jdbc.sql("SELECT recipe_name, target_plugin_id || '/' || device_profile_id FROM $schema.generation_run ORDER BY id")
                .query { rs, _ -> rs.getString(1) to rs.getString(2) }.list() shouldContainExactly listOf(
                "Radio" to "target-qdmr/dm32uv",
                "Gone" to "target-qdmr/qdmr-generic",
            )
            jdbc.sql("SELECT count(*) FROM information_schema.columns WHERE table_schema = :s AND table_name = 'recipe' AND column_name LIKE '%_id' AND column_name <> 'owner_id'")
                .param("s", schema).query(Int::class.java).single().let { listOf(it) } shouldContainExactly listOf(0)
        } finally {
            jdbc.sql("DROP SCHEMA IF EXISTS $schema CASCADE").update()
        }
    }
}
