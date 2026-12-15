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

import org.springframework.jdbc.core.simple.JdbcClient
import tools.jackson.databind.json.JsonMapper
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

/** Each user's edits to pool rows (ADR-0022): `repeater_edit`, `repeater_plan_edit` and `simplex_edit`. */
class PoolEditRepository(private val jdbc: JdbcClient, private val json: JsonMapper) {

    fun repeaterEdit(accountId: Long, repeaterId: Long): PoolEdit? =
        jdbc.sql("SELECT fields, hidden, plan_edited FROM repeater_edit WHERE account_id = :account AND repeater_id = :id")
            .param("account", accountId).param("id", repeaterId)
            .query { rs, _ -> PoolEdit(fields(rs), rs.getBoolean("hidden"), rs.getBoolean("plan_edited")) }
            .optional().orElse(null)

    /** Stores the edit, or deletes it (and the user's plan with it) when nothing is left. */
    fun saveRepeaterEdit(accountId: Long, repeaterId: Long, edit: PoolEdit, now: Instant) {
        if (edit.isEmpty()) {
            jdbc.sql("DELETE FROM repeater_edit WHERE account_id = :account AND repeater_id = :id")
                .param("account", accountId).param("id", repeaterId).update()
            return
        }
        jdbc.sql(
            """
            INSERT INTO repeater_edit (account_id, repeater_id, fields, hidden, plan_edited, updated_at)
            VALUES (:account, :id, CAST(:fields AS jsonb), :hidden, :planEdited, :now)
            ON CONFLICT (account_id, repeater_id) DO UPDATE SET fields = EXCLUDED.fields, hidden = EXCLUDED.hidden,
                plan_edited = EXCLUDED.plan_edited, updated_at = EXCLUDED.updated_at
            """,
        ).param("account", accountId).param("id", repeaterId).param("fields", json.writeValueAsString(edit.fields))
            .param("hidden", edit.hidden).param("planEdited", edit.planEdited).param("now", Timestamp.from(now)).update()
        if (!edit.planEdited) replacePlan(accountId, repeaterId, emptyList())
    }

    /** The user's own plan for a repeater. */
    fun plan(accountId: Long, repeaterId: Long): List<PlanEntry> =
        jdbc.sql(
            """
            SELECT p.timeslot, t.id, t.network, t.number, t.name FROM repeater_plan_edit p JOIN talkgroup t ON t.id = p.talkgroup_id
            WHERE p.account_id = :account AND p.repeater_id = :id ORDER BY p.timeslot, t.number, t.network
            """,
        ).param("account", accountId).param("id", repeaterId)
            .query { rs, _ ->
                PlanEntry(
                    YOUR_PLAN, Int.MAX_VALUE, rs.getInt("timeslot"), rs.getString("network"), rs.getInt("number"),
                    rs.getString("name"), "STATIC", rs.getLong("id"),
                )
            }
            .list()

    /** The user's plans of many repeaters at once, as [plan] gives each, by repeater id. */
    fun plans(accountId: Long, repeaterIds: Collection<Long>): Map<Long, List<PlanEntry>> =
        repeaterIds.distinct().chunked(ID_CHUNK).flatMap { ids ->
            jdbc.sql(
                """
                SELECT p.repeater_id, p.timeslot, t.id, t.network, t.number, t.name FROM repeater_plan_edit p JOIN talkgroup t ON t.id = p.talkgroup_id
                WHERE p.account_id = :account AND p.repeater_id IN (:ids) ORDER BY p.repeater_id, p.timeslot, t.number, t.network
                """,
            ).param("account", accountId).param("ids", ids)
                .query { rs, _ ->
                    rs.getLong("repeater_id") to PlanEntry(
                        YOUR_PLAN, Int.MAX_VALUE, rs.getInt("timeslot"), rs.getString("network"), rs.getInt("number"),
                        rs.getString("name"), "STATIC", rs.getLong("id"),
                    )
                }
                .list()
        }.groupBy({ it.first }, { it.second })

    /** Replaces the user's plan: (talkgroup id, timeslot) entries. The edit record must exist unless [entries] is empty. */
    fun replacePlan(accountId: Long, repeaterId: Long, entries: List<Pair<Long, Int>>) {
        jdbc.sql("DELETE FROM repeater_plan_edit WHERE account_id = :account AND repeater_id = :id")
            .param("account", accountId).param("id", repeaterId).update()
        entries.distinct().forEach { (talkgroupId, timeslot) ->
            jdbc.sql(
                """
                INSERT INTO repeater_plan_edit (account_id, repeater_id, talkgroup_id, timeslot)
                VALUES (:account, :id, :tg, :slot)
                """,
            ).param("account", accountId).param("id", repeaterId).param("tg", talkgroupId).param("slot", timeslot).update()
        }
    }

    /** A talkgroup the user can see with this network and number: their own first, then a shared one. */
    fun visibleTalkgroup(accountId: Long, network: String, number: Int): Long? =
        jdbc.sql(
            """
            SELECT id FROM talkgroup WHERE lower(network) = lower(:network) AND number = :number
              AND (owner_id IS NULL OR owner_id = :account)
            ORDER BY owner_id NULLS LAST LIMIT 1
            """,
        ).param("network", network).param("number", number).param("account", accountId)
            .query(Long::class.java).optional().orElse(null)

    fun simplexEdit(accountId: Long, channelId: Long): PoolEdit? =
        jdbc.sql("SELECT fields, hidden FROM simplex_edit WHERE account_id = :account AND simplex_channel_id = :id")
            .param("account", accountId).param("id", channelId)
            .query { rs, _ -> PoolEdit(fields(rs), rs.getBoolean("hidden")) }
            .optional().orElse(null)

    fun saveSimplexEdit(accountId: Long, channelId: Long, edit: PoolEdit, now: Instant) {
        if (edit.isEmpty()) {
            jdbc.sql("DELETE FROM simplex_edit WHERE account_id = :account AND simplex_channel_id = :id")
                .param("account", accountId).param("id", channelId).update()
            return
        }
        jdbc.sql(
            """
            INSERT INTO simplex_edit (account_id, simplex_channel_id, fields, hidden, updated_at)
            VALUES (:account, :id, CAST(:fields AS jsonb), :hidden, :now)
            ON CONFLICT (account_id, simplex_channel_id) DO UPDATE SET fields = EXCLUDED.fields, hidden = EXCLUDED.hidden,
                updated_at = EXCLUDED.updated_at
            """,
        ).param("account", accountId).param("id", channelId).param("fields", json.writeValueAsString(edit.fields))
            .param("hidden", edit.hidden).param("now", Timestamp.from(now)).update()
    }

    private fun fields(rs: ResultSet): Map<String, String?> =
        json.readTree(rs.getString("fields")).properties().associate { (key, value) -> key to (if (value.isNull) null else value.asString()) }

    companion object {
        /** The source name shown for a user's own plan. */
        const val YOUR_PLAN = "Your plan"

        /** How many ids one batched read binds, well within PostgreSQL's 65,535 parameters. */
        private const val ID_CHUNK = 5_000
    }
}
