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

import io.brulejr.pluginapi.ir.AnalogChannel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.parameter.ParameterOption
import io.brulejr.pluginapi.parameter.ParameterSpec
import io.brulejr.pluginapi.parameter.ParameterType
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.recipe.CodeplugEdits
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Step 12a: resolving a radio layer's radio-only settings (ADR-0047). */
class ChannelSettingsResolverTest {
    private val specs = listOf(
        ParameterSpec("power", "Power", ParameterType.Choice(listOf(ParameterOption("low", "Low"), ParameterOption("high", "High")))),
        ParameterSpec("rxOnly", "RX only", ParameterType.Bool, default = "false"),
        ParameterSpec("squelch", "Squelch level", ParameterType.Integer(0, 9), default = "3"),
    )
    private val ir = CodeplugIR(
        settings = RadioSettings(callsign = "N0CALL", dmrId = 1234567),
        channels = listOf("a", "b", "c").map { AnalogChannel(it, it.uppercase(), 146_520_000, 146_520_000, Power.HIGH, Bandwidth.WIDE) },
        zones = listOf(Zone("z1", "Weather", listOf("a", "b")), Zone("z2", "Other", listOf("b", "c"))),
    )
    private val resolver = ChannelSettingsResolver(specs, "edit:target-x/radio")

    @Test
    fun `no settings resolve to the defaults, with nothing reported`() {
        val resolved = resolver.resolve(ir, CodeplugEdits())
        resolved.of("a").values shouldContainExactly mapOf("rxOnly" to false, "squelch" to 3L)
        resolved.of("gone").values shouldContainExactly mapOf("rxOnly" to false, "squelch" to 3L)
        resolved.entries shouldBe emptyList()
    }

    @Test
    fun `the channel's value wins over its first zone's, which wins over the radio's`() {
        val edits = CodeplugEdits()
            .withRadioSettings(mapOf("squelch" to "5", "power" to "low"))
            .withZoneSettings("z1", mapOf("rxOnly" to "true", "squelch" to "7"))
            .withZoneSettings("z2", mapOf("squelch" to "1"))
            .withChannelSettings("a", mapOf("squelch" to "2"))
        val resolved = resolver.resolve(ir, edits)

        resolved.of("a").values shouldContainExactly mapOf("power" to "low", "rxOnly" to true, "squelch" to 2L)
        // b is in both zones: its first zone's values.
        resolved.of("b").values shouldContainExactly mapOf("power" to "low", "rxOnly" to true, "squelch" to 7L)
        resolved.of("c").values shouldContainExactly mapOf("power" to "low", "rxOnly" to false, "squelch" to 1L)
        resolved.entries.filter { it.code == "SETTING" }.map { it.detail } shouldContainExactlyInAnyOrder listOf(
            "Power: Low for 3 channels",
            "RX only: on for 2 channels of zone Weather",
            "Squelch level: 2 for 1 channel, set per channel",
            "Squelch level: 7 for 1 channel of zone Weather",
            "Squelch level: 1 for 1 channel of zone Other",
        )
    }

    @Test
    fun `a value the radio no longer takes, or for a gone channel or zone, is left out and reported`() {
        val edits = CodeplugEdits()
            .withRadioSettings(mapOf("volume" to "3", "squelch" to "11"))
            .withZoneSettings("gone-zone", mapOf("squelch" to "4"))
            .withChannelSettings("gone-channel", mapOf("rxOnly" to "true"))
        val resolved = resolver.resolve(ir, edits)

        resolved.of("a").values shouldContainExactly mapOf("rxOnly" to false, "squelch" to 3L)
        resolved.entries.filter { it.code == "EDIT_UNUSED" }.map { it.subject } shouldContainExactlyInAnyOrder
            listOf("volume", "squelch", "gone-zone", "gone-channel")
    }

    @Test
    fun `values are checked and kept in canonical form`() {
        ChannelSettingsResolver.check(specs, mapOf("rxOnly" to "ON", "squelch" to "04", "power" to null)) shouldContainExactly
            mapOf("rxOnly" to "true", "squelch" to "4", "power" to null)
        shouldThrow<CodeplugEditException> { ChannelSettingsResolver.check(specs, mapOf("squelch" to "")) }.errors.keys shouldBe setOf("squelch")
    }
}
