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

package io.brulejr.plugin

import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Instant

/** The admins' plugin switches (ADR-0037); a plugin without a row is on. */
class PluginSettingRepository(private val jdbc: JdbcClient) {

    fun settings(): List<PluginSetting> =
        jdbc.sql(
            """
            SELECT p.plugin_id, p.enabled, a.username, p.changed_at
              FROM plugin_setting p LEFT JOIN account a ON a.id = p.changed_by
            """.trimIndent(),
        ).query { rs, _ ->
            PluginSetting(rs.getString("plugin_id"), rs.getBoolean("enabled"), rs.getString("username"), rs.getTimestamp("changed_at").toInstant())
        }.list()

    fun save(pluginId: String, enabled: Boolean, changedBy: Long?, changedAt: Instant) {
        jdbc.sql(
            """
            INSERT INTO plugin_setting (plugin_id, enabled, changed_by, changed_at) VALUES (:id, :enabled, :by, :at)
            ON CONFLICT (plugin_id) DO UPDATE SET enabled = :enabled, changed_by = :by, changed_at = :at
            """.trimIndent(),
        ).param("id", pluginId).param("enabled", enabled).param("by", changedBy).param("at", java.sql.Timestamp.from(changedAt)).update()
    }
}
