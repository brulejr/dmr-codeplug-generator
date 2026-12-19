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

package io.brulejr.pluginapi.target

import io.brulejr.pluginapi.PluginDescriptor

/**
 * A radio, or a family of radios, a target can write for: its limits and features, and where its format needs
 * channel names unique ([channelNames], ADR-0052).
 */
data class DeviceProfile(
    val id: String,
    val name: String,
    val limits: DeviceLimits = DeviceLimits.NONE,
    val features: Set<DeviceFeature> = setOf(DeviceFeature.ANALOG, DeviceFeature.DMR, DeviceFeature.DUAL_TIMESLOT, DeviceFeature.SCAN_LISTS),
    val channelNames: ChannelNameScope = ChannelNameScope.ANY,
) {
    init {
        require(Regex(PluginDescriptor.ID_REGEX).matches(id)) { "device profile id '$id' must match ${PluginDescriptor.ID_REGEX}" }
        require(name.isNotBlank()) { "device profile '$id' needs a name" }
    }
}
