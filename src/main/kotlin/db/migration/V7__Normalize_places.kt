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

package db.migration

import io.brulejr.pluginapi.place.Places
import org.flywaydb.core.api.migration.BaseJavaMigration
import org.flywaydb.core.api.migration.Context
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.JsonNodeFactory
import tools.jackson.databind.node.ObjectNode
import java.sql.Connection
import java.sql.Types

/**
 * Normalizes the places and networks already stored (ADR-0027): merged repeaters, each
 * source's provenance, pool edits, talkgroups (merging any that become the same) and recipe
 * filters. New data is normalized as it arrives.
 */
@Suppress("ClassName")
class V7__Normalize_places : BaseJavaMigration() {

    override fun migrate(context: Context) {
        val connection = context.connection
        repeaters(connection)
        provenance(connection)
        edits(connection)
        talkgroups(connection)
        recipes(connection)
    }

    private fun repeaters(c: Connection) {
        val rows = c.query("SELECT id, region, country, network FROM repeater") {
            Row(it.getLong(1), it.getString(2), it.getString(3), it.getString(4))
        }
        c.prepareStatement("UPDATE repeater SET region = ?, network = ? WHERE id = ?").use { update ->
            rows.forEach { row ->
                val region = Places.region(row.region, row.country)
                val network = Places.network(row.network)
                if (region != row.region || network != row.network) {
                    update.setString(1, region)
                    update.setString(2, network)
                    update.setLong(3, row.id)
                    update.addBatch()
                }
            }
            update.executeBatch()
        }
    }

    private fun provenance(c: Connection) {
        data class Prov(val sourceId: Long, val key: String, val region: String?, val country: String?, val network: String?)
        val rows = c.query("SELECT source_id, native_key, fields->>'region', fields->>'country', fields->>'network' FROM repeater_provenance") {
            Prov(it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5))
        }
        c.prepareStatement(
            "UPDATE repeater_provenance SET fields = fields || jsonb_build_object('region', ?::text, 'network', ?::text) " +
                "WHERE source_id = ? AND native_key = ?",
        ).use { update ->
            rows.forEach { row ->
                val region = Places.region(row.region, row.country)
                val network = Places.network(row.network)
                if (region != row.region || network != row.network) {
                    update.setString(1, region)
                    update.setString(2, network)
                    update.setLong(3, row.sourceId)
                    update.setString(4, row.key)
                    update.addBatch()
                }
            }
            update.executeBatch()
        }
    }

    /** Edited regions and networks; a region takes the edited country, else the repeater's. */
    private fun edits(c: Connection) {
        data class Edit(val account: Long, val repeater: Long, val fields: String, val country: String?)
        val rows = c.query(
            "SELECT e.account_id, e.repeater_id, e.fields::text, r.country FROM repeater_edit e JOIN repeater r ON r.id = e.repeater_id " +
                "WHERE e.fields ? 'region' OR e.fields ? 'network'",
        ) { Edit(it.getLong(1), it.getLong(2), it.getString(3), it.getString(4)) }
        c.prepareStatement("UPDATE repeater_edit SET fields = ?::jsonb WHERE account_id = ? AND repeater_id = ?").use { update ->
            rows.forEach { row ->
                val fields = JSON.readTree(row.fields) as ObjectNode
                val before = fields.toString()
                if (fields.has("region")) {
                    val country = fields.get("country")?.takeUnless { it.isNull }?.asString() ?: row.country
                    fields.putText("region", Places.region(fields.get("region").textOrNull(), country))
                }
                if (fields.has("network")) fields.putText("network", Places.network(fields.get("network").textOrNull()))
                if (fields.toString() != before) {
                    update.setString(1, fields.toString())
                    update.setLong(2, row.account)
                    update.setLong(3, row.repeater)
                    update.addBatch()
                }
            }
            update.executeBatch()
        }
    }

    /** Renames talkgroup networks; where two become one, plans move to the one kept. */
    private fun talkgroups(c: Connection) {
        data class Tg(val id: Long, val owner: Long?, val network: String, val number: Int, val name: String?)
        val rows = c.query("SELECT id, owner_id, network, number, name FROM talkgroup ORDER BY id") {
            Tg(it.getLong(1), it.getObject(2)?.let { _ -> it.getLong(2) }, it.getString(3), it.getInt(4), it.getString(5))
        }
        val kept = mutableMapOf<Triple<Long?, String, Int>, Tg>()
        // Rows already spelled right come first and are kept, so a rename never collides.
        rows.sortedBy { (Places.network(it.network) ?: it.network.trim()) != it.network }.forEach { tg ->
            val network = Places.network(tg.network) ?: tg.network.trim()
            val key = Triple(tg.owner, network.lowercase(), tg.number)
            val into = kept[key]
            if (into == null) {
                kept[key] = tg
                if (network != tg.network) c.update("UPDATE talkgroup SET network = ? WHERE id = ?", network, tg.id)
            } else {
                c.update(
                    "INSERT INTO talkgroup_assignment (repeater_id, talkgroup_id, timeslot, source_id, kind, last_run_id) " +
                        "SELECT repeater_id, ?, timeslot, source_id, kind, last_run_id FROM talkgroup_assignment WHERE talkgroup_id = ? " +
                        "ON CONFLICT DO NOTHING",
                    into.id, tg.id,
                )
                c.update(
                    "INSERT INTO repeater_plan_edit (account_id, repeater_id, talkgroup_id, timeslot) " +
                        "SELECT account_id, repeater_id, ?, timeslot FROM repeater_plan_edit WHERE talkgroup_id = ? ON CONFLICT DO NOTHING",
                    into.id, tg.id,
                )
                if (into.name == null && tg.name != null) {
                    c.update("UPDATE talkgroup SET name = ? WHERE id = ?", tg.name, into.id)
                    kept[key] = into.copy(name = tg.name)
                }
                c.update("DELETE FROM talkgroup WHERE id = ?", tg.id)
            }
        }
    }

    /** Recipe filters: countries as codes, regions as ISO 3166-2 where known. */
    private fun recipes(c: Connection) {
        val rows = c.query("SELECT id, spec::text FROM recipe") { it.getLong(1) to it.getString(2) }
        c.prepareStatement("UPDATE recipe SET spec = ?::jsonb WHERE id = ?").use { update ->
            rows.forEach { (id, text) ->
                val spec = JSON.readTree(text) as ObjectNode
                val before = spec.toString()
                (spec.get("selection") as? ObjectNode)?.let { selection ->
                    val country = selection.get("country")?.textOrNull()
                    selection.putText("country", Places.country(country))
                    (selection.get("regions") as? ArrayNode)?.let { selection.set("regions", array(it) { r -> Places.region(r, country) }) }
                }
                (spec.get("contacts") as? ObjectNode)?.let { contacts ->
                    val countries = (contacts.get("countries") as? ArrayNode)?.toList()?.map { it.asString() }.orEmpty()
                    (contacts.get("countries") as? ArrayNode)?.let { contacts.set("countries", array(it) { co -> Places.country(co) }) }
                    (contacts.get("regions") as? ArrayNode)?.let { contacts.set("regions", array(it) { r -> Places.region(r, countries.singleOrNull()) }) }
                }
                if (spec.toString() != before) {
                    update.setString(1, spec.toString())
                    update.setLong(2, id)
                    update.addBatch()
                }
            }
            update.executeBatch()
        }
    }

    private data class Row(val id: Long, val region: String?, val country: String?, val network: String?)

    private fun array(values: ArrayNode, map: (String) -> String?): ArrayNode {
        val out = JsonNodeFactory.instance.arrayNode()
        values.toList().map { it.asString() }.mapNotNull(map).distinct().forEach { out.add(it) }
        return out
    }

    private fun tools.jackson.databind.JsonNode.textOrNull(): String? = if (isNull) null else asString()

    private fun ObjectNode.putText(field: String, value: String?) {
        if (value == null) putNull(field) else put(field, value)
    }

    private fun <T> Connection.query(sql: String, map: (java.sql.ResultSet) -> T): List<T> =
        createStatement().use { st -> st.executeQuery(sql).use { rs -> buildList { while (rs.next()) add(map(rs)) } } }

    private fun Connection.update(sql: String, vararg args: Any?) {
        prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a ->
                when (a) {
                    null -> st.setNull(i + 1, Types.VARCHAR)
                    is Long -> st.setLong(i + 1, a)
                    is Int -> st.setInt(i + 1, a)
                    else -> st.setString(i + 1, a.toString())
                }
            }
            st.executeUpdate()
        }
    }

    private companion object {
        val JSON: JsonMapper = JsonMapper.builder().build()
    }
}
