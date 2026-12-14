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

package io.brulejr.plugins.source.cpeditorimport

import io.brulejr.pluginapi.codeplug.CodeplugChannel
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * Reads the channels of a CPEditor JSON codeplug: `Zones`, each with its `Channels`, and the
 * `Contacts` that give a channel's `Contact Name` its talkgroup number. Everything else in the
 * file (device info, settings, scan lists) is ignored.
 */
class CpeditorJsonReader(private val mapper: JsonMapper = JsonMapper()) {

    fun read(text: String, warn: (String, Int?) -> Unit): List<CodeplugChannel> {
        val root = try {
            mapper.readTree(text)
        } catch (e: JacksonException) {
            throw IllegalArgumentException("the file is not valid JSON: ${e.originalMessage}")
        }
        val zones = root.get("Zones")
        require(zones != null && zones.isArray) { "the file has no Zones list; is it a CPEditor codeplug?" }
        val contacts = contacts(root.get("Contacts"))
        val channels = mutableListOf<CodeplugChannel>()
        for (zone in zones) {
            val zoneName = zone.text("Name")?.takeIf { it.isNotBlank() } ?: continue
            val list = zone.get("Channels") ?: continue
            for (channel in list) {
                val name = channel.text("Name").orEmpty().ifBlank { "(unnamed)" }
                try {
                    channels += channel(zoneName, name, channel, contacts)
                } catch (e: IllegalArgumentException) {
                    warn("$zoneName / $name skipped: ${e.message}", null)
                }
            }
        }
        return channels
    }

    private fun channel(zone: String, name: String, node: JsonNode, contacts: Map<String, Contact>): CodeplugChannel {
        val digital = cpeDigital(node.text("Type"))
        val contactName = node.text("Contact Name")?.takeUnless { cpeNoContact(it) }
        val contact = contactName?.let { contacts[it] }
        return CodeplugChannel(
            zone = zone,
            name = name,
            rxHz = cpeHertz("Rx Freq", node.text("Rx Freq")),
            txHz = cpeHertz("Tx Freq", node.text("Tx Freq")),
            digital = digital,
            timeslot = if (digital) cpeTimeslot(node.text("TS Rx")) else null,
            colorCode = if (digital) cpeColorCode(node.text("RX CC")) else null,
            contactName = if (digital) contactName else null,
            contactNumber = if (digital) contact?.number else null,
            contactIsGroup = digital && contact?.group == true,
            txTone = if (digital) null else cpeTone(node.text("Tone Type Tx"), node.text("Tone Tx")),
            rxTone = if (digital) null else cpeTone(node.text("Tone Type Rx"), node.text("Tone Rx")),
        )
    }

    private fun contacts(node: JsonNode?): Map<String, Contact> {
        if (node == null || !node.isArray) return emptyMap()
        return node.mapNotNull { c ->
            val name = c.text("Name") ?: return@mapNotNull null
            val number = c.text("DMR ID")?.trim()?.toIntOrNull() ?: return@mapNotNull null
            name to Contact(number, c.text("Type").equals("Group", ignoreCase = true))
        }.toMap()
    }

    private data class Contact(val number: Int, val group: Boolean)

    private fun JsonNode.text(field: String): String? {
        val value = get(field) ?: return null
        return if (value.isNull || value.isContainer) null else value.asString()
    }
}
