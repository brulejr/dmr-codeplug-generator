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

package io.brulejr.plugins.source.qdmrimport

import io.brulejr.pluginapi.codeplug.CodeplugChannel
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.radio.Tone
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.error.YAMLException
import java.math.BigDecimal

/**
 * Reads the channels of a qdmr YAML codeplug (ADR-0041): `channels` (`dmr` and `fm`), the
 * `zones` that list them, and the `contacts` a DMR channel's `contact` names. A channel appears
 * once per zone it is listed in, and once with no zone when no zone lists it. Everything else
 * (settings, radio IDs, scan lists, roaming, positioning) is ignored.
 */
class QdmrYamlReader {

    fun read(text: String, warn: (String, Int?) -> Unit): List<CodeplugChannel> {
        val root = try {
            val options = LoaderOptions().apply {
                codePointLimit = MAX_CODE_POINTS
                isAllowDuplicateKeys = false
            }
            Yaml(TagIgnoringConstructor(options)).load<Any?>(text)
        } catch (e: YAMLException) {
            throw IllegalArgumentException("the file is not valid YAML: ${e.message?.lineSequence()?.firstOrNull()}")
        }
        require(root is Map<*, *>) { "the file is not a qdmr codeplug: it has no top-level keys" }
        val list = root["channels"]
        require(list is List<*>) { "the file has no channels list; is it a qdmr codeplug?" }

        val contacts = contacts(root["contacts"])
        val zones = zones(root["zones"])
        val channels = mutableListOf<CodeplugChannel>()
        for (entry in list) {
            val (kind, fields) = entry.single() ?: continue.also { warn("a channel entry that is not one dmr or fm channel was skipped", null) }
            val id = fields.text("id")
            val name = fields.text("name") ?: id ?: "(unnamed)"
            val inZones = id?.let { zones[it] }.orEmpty().ifEmpty { listOf("") }
            val channel = try {
                when (kind) {
                    "dmr" -> digital(name, fields, contacts, warn)
                    "fm", "analog" -> analog(name, fields)
                    else -> null.also { warn("$name: a $kind channel is neither DMR nor FM; skipped", null) }
                }
            } catch (e: IllegalArgumentException) {
                null.also { warn("$name skipped: ${e.message}", null) }
            } ?: continue
            inZones.forEach { zone -> channels += channel.copy(zone = zone) }
        }
        return channels
    }

    private fun digital(name: String, fields: Map<*, *>, contacts: Map<String, Contact>, warn: (String, Int?) -> Unit): CodeplugChannel {
        val ref = fields.text("contact")?.takeUnless { it.equals("None", ignoreCase = true) || it == "~" }
        val contact = ref?.let { id -> contacts[id] ?: null.also { warn("$name: contact $id is not in the contacts list", null) } }
        return CodeplugChannel(
            zone = "",
            name = name,
            rxHz = hertz("rxFrequency", fields.text("rxFrequency")),
            txHz = hertz("txFrequency", fields.text("txFrequency")),
            digital = true,
            timeslot = when (fields.text("timeSlot")?.uppercase()) {
                "TS1", "1" -> Timeslot.TS1
                "TS2", "2" -> Timeslot.TS2
                else -> null
            },
            colorCode = fields.text("colorCode")?.toIntOrNull()?.takeIf { it in 0..15 },
            contactName = contact?.name,
            contactNumber = contact?.number,
            contactIsGroup = contact?.group == true,
        )
    }

    private fun analog(name: String, fields: Map<*, *>) = CodeplugChannel(
        zone = "",
        name = name,
        rxHz = hertz("rxFrequency", fields.text("rxFrequency")),
        txHz = hertz("txFrequency", fields.text("txFrequency")),
        digital = false,
        txTone = tone(fields["txTone"]),
        rxTone = tone(fields["rxTone"]),
    )

    /** Digital contacts by qdmr id; DTMF contacts and others are not talkgroups. */
    private fun contacts(node: Any?): Map<String, Contact> = (node as? List<*>).orEmpty().mapNotNull { entry ->
        val (kind, fields) = entry.single() ?: return@mapNotNull null
        if (kind != "dmr") return@mapNotNull null
        val id = fields.text("id") ?: return@mapNotNull null
        val number = fields.text("number")?.toIntOrNull() ?: return@mapNotNull null
        id to Contact(fields.text("name"), number, fields.text("type").equals("GroupCall", ignoreCase = true))
    }.toMap()

    /** The zones each channel id is listed in, in zone order, from both the A and B lists. */
    private fun zones(node: Any?): Map<String, List<String>> {
        val byChannel = linkedMapOf<String, MutableList<String>>()
        (node as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().forEach { zone ->
            val name = zone.text("name") ?: zone.text("id") ?: return@forEach
            listOf("A", "B").flatMap { (zone[it] as? List<*>).orEmpty() }.map { it.toString() }.distinct().forEach { id ->
                byChannel.getOrPut(id) { mutableListOf() }.let { if (name !in it) it += name }
            }
        }
        return byChannel
    }

    private data class Contact(val name: String?, val number: Int, val group: Boolean)

    /** A list entry of the form `- dmr: {...}`: its one key and its fields. */
    private fun Any?.single(): Pair<String, Map<*, *>>? {
        val map = this as? Map<*, *> ?: return null
        val (key, value) = map.entries.singleOrNull() ?: return null
        return (value as? Map<*, *>)?.let { key.toString() to it }
    }

    private fun Map<*, *>.text(key: String): String? = this[key]?.toString()?.trim()?.ifEmpty { null }

    companion object {
        private const val MAX_CODE_POINTS = 20 * 1024 * 1024
        private val FREQUENCY = Regex("""^([0-9]+(?:\.[0-9]+)?)\s*(MHz|kHz|Hz)?$""", RegexOption.IGNORE_CASE)
        private val CTCSS = Regex("""^([0-9]+(?:\.[0-9]+)?)\s*(Hz)?$""", RegexOption.IGNORE_CASE)
        private val DCS = Regex("""^([ni]?)([0-7]{3})$""", RegexOption.IGNORE_CASE)

        /** `439.5625 MHz` in Hz; a bare number is in MHz, as qdmr writes them. */
        fun hertz(field: String, text: String?): Long {
            val match = FREQUENCY.matchEntire(text?.trim().orEmpty())
                ?: throw IllegalArgumentException("$field '${text.orEmpty()}' is not a frequency such as 446.0 MHz")
            val value = BigDecimal(match.groupValues[1])
            val hz = when (match.groupValues[2].lowercase()) {
                "khz" -> value.movePointRight(3)
                "hz" -> value
                else -> value.movePointRight(6)
            }.toLong()
            require(hz > 0) { "$field must be positive" }
            return hz
        }

        /** `~` or none, `{ctcss: 67.0 Hz}`, `{dcs: n023}` or, inverted, `{dcs: i023}`. */
        fun tone(node: Any?): Tone? {
            val map = node as? Map<*, *> ?: return null
            map["ctcss"]?.toString()?.trim()?.let { text ->
                val match = CTCSS.matchEntire(text) ?: throw IllegalArgumentException("CTCSS tone '$text' is not a frequency such as 67.0 Hz")
                return Tone.Ctcss(BigDecimal(match.groupValues[1]).movePointRight(1).toInt())
            }
            map["dcs"]?.toString()?.trim()?.let { text ->
                val match = DCS.matchEntire(text) ?: throw IllegalArgumentException("DCS code '$text' is not a code such as n023")
                return Tone.Dcs(match.groupValues[2].toInt(), match.groupValues[1].equals("i", ignoreCase = true))
            }
            return null
        }
    }
}
