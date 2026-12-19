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
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.Instant

/** A recipe's hand edits to its codeplug, one row per layer (ADR-0045): `recipe_codeplug_edit`. */
class CodeplugEditRepository(private val jdbc: JdbcClient, private val json: JsonMapper) {

    /** The layer's edits; none when it has no row. */
    fun edits(recipeId: Long, layer: String): CodeplugEdits =
        jdbc.sql("SELECT edits FROM recipe_codeplug_edit WHERE recipe_id = :recipe AND layer = :layer")
            .param("recipe", recipeId).param("layer", layer)
            .query { rs, _ -> read(rs.getString(1)) }
            .optional().orElse(CodeplugEdits())

    /** Read by hand: a field cleared by an edit is a JSON null inside a map, which a typed read refuses. */
    private fun read(text: String): CodeplugEdits {
        val root = json.readTree(text)
        val channels = root.path("channels").properties().associate { (id, fields) ->
            id to fields.properties().associate { (field, value) -> field to value.takeUnless { it.isNull }?.asString() }
        }
        val zones = root.path("zones").takeIf { it.isArray }?.toList()?.map { zone: JsonNode ->
            LayoutZone(zone.path("id").asString(), zone.path("name").asString(), strings(zone.path("channelIds")))
        }
        val scanLists = root.path("scanLists").takeIf { it.isArray }?.toList()?.map { list: JsonNode ->
            LayoutScanList(list.path("id").asString(), list.path("name").asString(), strings(list.path("channelIds")))
        }
        val added = root.path("added").toList().map { channel: JsonNode ->
            AddedChannel(
                id = channel.path("id").asString(),
                zoneId = channel.path("zoneId").takeUnless { it.isNull || it.isMissingNode }?.asString(),
                fields = channel.path("fields").properties().associate { (field, value) -> field to value.takeUnless { it.isNull }?.asString() },
            )
        }
        val settings = nested(root.path("settings"))
        val zoneSettings = nested(root.path("zoneSettings"))
        val radioSettings = flat(root.path("radioSettings"))
        return CodeplugEdits(
            v = root.path("v").asInt(CodeplugEdits.VERSION),
            channels = channels,
            hidden = strings(root.path("hidden")).toSet(),
            zones = zones,
            unzoned = strings(root.path("unzoned")),
            scanLists = scanLists,
            unscanned = strings(root.path("unscanned")),
            added = added,
            settings = settings,
            zoneSettings = zoneSettings,
            radioSettings = radioSettings,
        )
    }

    private fun nested(node: JsonNode): Map<String, Map<String, String?>> =
        node.properties().associate { (id, values) -> id to flat(values) }

    private fun flat(node: JsonNode): Map<String, String?> =
        node.properties().associate { (key, value) -> key to value.takeUnless { it.isNull }?.asString() }

    private fun strings(node: JsonNode): List<String> = node.toList().map { item: JsonNode -> item.asString() }

    /** Stores the layer's edits, or deletes its row when nothing is left. */
    fun save(recipeId: Long, layer: String, edits: CodeplugEdits, now: Instant) {
        if (edits.isEmpty()) {
            delete(recipeId, layer)
            return
        }
        jdbc.sql(
            """
            INSERT INTO recipe_codeplug_edit (recipe_id, layer, edits, updated_at)
            VALUES (:recipe, :layer, CAST(:edits AS jsonb), :now)
            ON CONFLICT (recipe_id, layer) DO UPDATE SET edits = EXCLUDED.edits, updated_at = EXCLUDED.updated_at
            """,
        ).param("recipe", recipeId).param("layer", layer).param("edits", json.writeValueAsString(edits))
            .param("now", Timestamp.from(now)).update()
    }

    /** The layers of [recipeId] that hold edits: a layer left with none has no row. */
    fun layers(recipeId: Long): Set<String> =
        jdbc.sql("SELECT layer FROM recipe_codeplug_edit WHERE recipe_id = :recipe")
            .param("recipe", recipeId).query(String::class.java).list().filterNotNull().toSet()

    fun delete(recipeId: Long, layer: String) {
        jdbc.sql("DELETE FROM recipe_codeplug_edit WHERE recipe_id = :recipe AND layer = :layer")
            .param("recipe", recipeId).param("layer", layer).update()
    }

    /** Deletes the layers other than [kept], which is never empty, as a recipe's targets change. */
    fun deleteOtherLayers(recipeId: Long, kept: Set<String>) {
        jdbc.sql("DELETE FROM recipe_codeplug_edit WHERE recipe_id = :recipe AND layer NOT IN (:kept)")
            .param("recipe", recipeId).param("kept", kept.toList()).update()
    }

    /** Copies every layer of [fromId] to [toId], as Copy does (ADR-0045). */
    fun copy(fromId: Long, toId: Long, now: Instant) {
        jdbc.sql(
            """
            INSERT INTO recipe_codeplug_edit (recipe_id, layer, edits, updated_at)
            SELECT :to, layer, edits, :now FROM recipe_codeplug_edit WHERE recipe_id = :from
            """,
        ).param("from", fromId).param("to", toId).param("now", Timestamp.from(now)).update()
    }
}
