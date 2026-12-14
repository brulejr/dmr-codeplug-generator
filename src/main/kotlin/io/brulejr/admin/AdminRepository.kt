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

package io.brulejr.admin

import org.springframework.jdbc.core.simple.JdbcClient

/** Reads accounts with what each owns, for the admin Users page (ADR-0036). */
class AdminRepository(private val jdbc: JdbcClient) {

    fun users(): List<AdminUser> =
        jdbc.sql(
            """
            SELECT a.id, a.username, a.email, a.callsign, a.dmr_id, a.admin, a.created_at, a.last_login_at,
                   (SELECT count(*) FROM recipe r WHERE r.owner_id = a.id)         AS recipes,
                   (SELECT count(*) FROM source s WHERE s.owner_id = a.id)         AS imports,
                   (SELECT count(*) FROM generation_run g WHERE g.owner_id = a.id) AS generations
              FROM account a
             ORDER BY lower(a.username), a.id
            """.trimIndent(),
        ).query { rs, _ ->
            AdminUser(
                id = rs.getLong("id"),
                username = rs.getString("username"),
                email = rs.getString("email"),
                callsign = rs.getString("callsign"),
                dmrId = rs.getObject("dmr_id") as Int?,
                admin = rs.getBoolean("admin"),
                firstLogin = rs.getTimestamp("created_at").toInstant(),
                lastLogin = rs.getTimestamp("last_login_at").toInstant(),
                recipes = rs.getLong("recipes"),
                imports = rs.getLong("imports"),
                generations = rs.getLong("generations"),
            )
        }.list()
}
