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

package io.brulejr.generation

import io.brulejr.account.Account
import io.brulejr.account.AccountService
import io.brulejr.account.LoginIdentity
import io.brulejr.recipe.CodeplugEdits
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * A recipe's hand edits to its codeplug (ADR-0045), one layer at a time: `?layer=common`, the
 * default and, until step 10e, the only one. Reading needs a recipe the viewer owns or has been
 * shared; every change needs one they own, and is a 404 otherwise.
 */
@RestController
@RequestMapping("/api/recipes/{id}/codeplug/edits")
class CodeplugEditController(
    private val codeplugEditService: CodeplugEditService,
    private val accountService: AccountService,
) {

    /** The layer's edits, with `unused` naming the edited channels the codeplug lacks now. */
    @GetMapping
    fun edits(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
    ): CodeplugEditsView = codeplugEditService.edits(viewer(authentication), id, layer)

    /** Sets channel fields: `{"name": "Parrot Hill", "scanList": null}`; null clears the scan list. */
    @PatchMapping("/channels/{channelId}")
    fun setFields(
        authentication: Authentication,
        @PathVariable id: Long,
        @PathVariable channelId: String,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestBody fields: Map<String, String?>,
    ): CodeplugEditsView = codeplugEditService.setFields(viewer(authentication), id, layer, channelId, fields)

    /** Undoes the edit to one field of a channel. */
    @DeleteMapping("/channels/{channelId}/{field}")
    fun undo(
        authentication: Authentication,
        @PathVariable id: Long,
        @PathVariable channelId: String,
        @PathVariable field: String,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
    ): CodeplugEditsView = codeplugEditService.undo(viewer(authentication), id, layer, channelId, field)

    /** Removes every edit of one channel, as for an edit whose channel is gone. */
    @DeleteMapping("/channels/{channelId}")
    fun forget(
        authentication: Authentication,
        @PathVariable id: Long,
        @PathVariable channelId: String,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
    ): CodeplugEditsView = codeplugEditService.forget(viewer(authentication), id, layer, channelId)

    /** Hides a channel or shows it again: `{"hidden": true}`. */
    @PutMapping("/hidden/{channelId}")
    fun setHidden(
        authentication: Authentication,
        @PathVariable id: Long,
        @PathVariable channelId: String,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestBody body: Map<String, Boolean>,
    ): CodeplugEditsView {
        val hidden = body["hidden"] ?: throw CodeplugEditException(mapOf("hidden" to "is required: true or false"))
        return codeplugEditService.setHidden(viewer(authentication), id, layer, channelId, hidden)
    }

    /**
     * Sets the whole zone layout: `{"zones": [{"id": "zone-hill", "name": "Hill", "channelIds": [...]}],
     * "unzoned": [...]}`. Channels it leaves out that the codeplug has are put back as new ones.
     */
    @PutMapping("/zones")
    fun setLayout(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestBody body: ZoneLayoutRequest,
    ): CodeplugEditsView = codeplugEditService.setLayout(viewer(authentication), id, layer, body.zones, body.unzoned)

    /**
     * Adds a channel that exists only in this recipe: `{"kind": "fm", "name": "Calling", "rxMhz": "146.52",
     * "zone": "zone-hill"}`, or for DMR with `colorCode`, `timeslot`, `network` and `talkgroup`.
     * `zone` is a zone id of the layer's zones; leave it out for no zone.
     */
    @PostMapping("/channels")
    fun add(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestBody body: Map<String, String?>,
    ): ResponseEntity<AddedChannelResult> {
        val (edits, channelId) = codeplugEditService.add(viewer(authentication), id, layer, body - "zone", body["zone"]?.ifBlank { null })
        return ResponseEntity.status(HttpStatus.CREATED).body(AddedChannelResult(channelId, edits))
    }

    /** Removes a channel added by hand, from its zone too. */
    @DeleteMapping("/added/{channelId}")
    fun removeAdded(
        authentication: Authentication,
        @PathVariable id: Long,
        @PathVariable channelId: String,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
    ): CodeplugEditsView = codeplugEditService.removeAdded(viewer(authentication), id, layer, channelId)

    /** Drops the zone layout, so the transforms' zones show again. */
    @DeleteMapping("/zones")
    fun undoLayout(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
    ): CodeplugEditsView = codeplugEditService.undoLayout(viewer(authentication), id, layer)

    /**
     * Sets the whole scan list layout (ADR-0050): `{"scanLists": [{"id": "scan-hill", "name": "Hill", "channelIds": [...]}],
     * "unscanned": [...]}`. It takes over the channels' scan list edits.
     */
    @PutMapping("/scan-lists")
    fun setScanLayout(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestBody body: ScanListLayoutRequest,
    ): CodeplugEditsView = codeplugEditService.setScanLayout(viewer(authentication), id, layer, body.scanLists, body.unscanned)

    /** Drops the scan list layout, so the transforms' scan lists show again. */
    @DeleteMapping("/scan-lists")
    fun undoScanLayout(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
    ): CodeplugEditsView = codeplugEditService.undoScanLayout(viewer(authentication), id, layer)

    /** Removes every channel field edit and hidden channel, keeping the zone layout. */
    @DeleteMapping("/channels")
    fun undoChannels(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
    ): CodeplugEditsView = codeplugEditService.undoChannels(viewer(authentication), id, layer)

    /** Removes every edit of the layer. */
    @DeleteMapping
    fun reset(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
    ): CodeplugEditsView = codeplugEditService.reset(viewer(authentication), id, layer)

    /** The radio-only settings the layer's radio offers (ADR-0047): key, label, type, default. None for the common layer. */
    @GetMapping("/settings/spec")
    fun settingSpecs(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
    ): List<ChannelSettingSpec> = codeplugEditService.settingSpecs(viewer(authentication), id, layer).map(ChannelSettingSpec::of)

    /** Sets radio-only settings for the whole radio: `{"rxOnly": "true", "squelch": null}`; null clears one. */
    @PutMapping("/settings/radio")
    fun setRadioSettings(
        authentication: Authentication,
        @PathVariable id: Long,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestBody values: Map<String, String?>,
    ): CodeplugEditsView = codeplugEditService.setSettings(viewer(authentication), id, layer, SettingsLevel.RADIO, null, values)

    /** Sets radio-only settings for one zone of the radio's fitted codeplug, over the radio's. */
    @PutMapping("/settings/zones/{zoneId}")
    fun setZoneSettings(
        authentication: Authentication,
        @PathVariable id: Long,
        @PathVariable zoneId: String,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestBody values: Map<String, String?>,
    ): CodeplugEditsView = codeplugEditService.setSettings(viewer(authentication), id, layer, SettingsLevel.ZONE, zoneId, values)

    /** Sets radio-only settings for one channel, over its zone's and the radio's. */
    @PutMapping("/settings/channels/{channelId}")
    fun setChannelSettings(
        authentication: Authentication,
        @PathVariable id: Long,
        @PathVariable channelId: String,
        @RequestParam(defaultValue = CodeplugEdits.COMMON) layer: String,
        @RequestBody values: Map<String, String?>,
    ): CodeplugEditsView = codeplugEditService.setSettings(viewer(authentication), id, layer, SettingsLevel.CHANNEL, channelId, values)

    @ExceptionHandler(CodeplugEditException::class)
    fun refused(e: CodeplugEditException): ResponseEntity<Map<String, Any>> = ResponseEntity.badRequest().body(mapOf("errors" to e.errors))

    @ExceptionHandler(NoSuchElementException::class)
    fun notFound(): ResponseEntity<Void> = ResponseEntity.notFound().build()

    @ExceptionHandler(GenerationRefusedException::class)
    fun cannotBuild(e: GenerationRefusedException): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(HttpStatus.CONFLICT).body(mapOf("error" to e.message))

    private fun viewer(authentication: Authentication): Account = accountService.currentAccount(LoginIdentity.of(authentication))
}
