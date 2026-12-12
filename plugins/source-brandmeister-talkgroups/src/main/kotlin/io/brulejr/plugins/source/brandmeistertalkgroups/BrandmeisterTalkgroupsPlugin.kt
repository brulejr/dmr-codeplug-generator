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

package io.brulejr.plugins.source.brandmeistertalkgroups

import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.SourceTerms
import io.brulejr.pluginapi.radio.DmrLimits
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourcePlugin
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.brulejr.pluginapi.source.StoragePolicy
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper
import java.net.URI

/**
 * Every BrandMeister talkgroup and its name, from BrandMeister's API (ADR-0026): a shared
 * feed with no settings. The list is a JSON object of talkgroup number to name, such as
 * `{"91": "Worldwide", "3150": "Vermont"}`.
 */
class BrandmeisterTalkgroupsPlugin(datafill: BrandmeisterTalkgroupsDatafill) : SourcePlugin {
    private val url = URI(datafill.url)
    private val json = JsonMapper.builder().build()

    override val descriptor = PluginDescriptor(
        id = ID,
        version = "1.0.0",
        kind = PluginKind.SOURCE,
        name = "BrandMeister talkgroups",
        description = "Every talkgroup on the BrandMeister network, with its name, from BrandMeister's API.",
        terms = SourceTerms(attribution = "Talkgroups from BrandMeister", attributionUrl = "https://brandmeister.network/"),
    )

    override val storagePolicy = StoragePolicy.PERSIST

    override fun fetch(ctx: SourceContext): SourceBatch {
        val root = ctx.http.get(url, mapOf("Accept" to "application/json")).use { response ->
            try {
                json.readTree(response.body)
            } catch (e: JacksonException) {
                throw IllegalArgumentException("BrandMeister's talkgroup list is not JSON: ${e.originalMessage}")
            }
        }
        require(root.isObject) { "BrandMeister's talkgroup list is not a JSON object of number to name" }
        val talkgroups = root.properties().mapNotNull { (key, value) ->
            val number = key.trim().toIntOrNull()
            when {
                number == null || number !in DmrLimits.DMR_IDS -> {
                    ctx.warn("'$key' is not a talkgroup number; left out")
                    null
                }
                !value.isString && !value.isNull -> {
                    ctx.warn("talkgroup $number has no text name; stored without one")
                    SourceTalkgroup(NETWORK, number)
                }
                else -> SourceTalkgroup(NETWORK, number, value.stringValue()?.trim()?.ifEmpty { null }?.take(MAX_NAME))
            }
        }
        require(talkgroups.isNotEmpty()) { "BrandMeister's talkgroup list is empty" }
        return SourceBatch(talkgroups = talkgroups)
    }

    companion object {
        const val ID = "source-brandmeister-talkgroups"
        const val NETWORK = "BrandMeister"

        /** The `talkgroup.name` column's width. */
        private const val MAX_NAME = 200
    }
}
