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

/** A radio's hard limits (PLAN.md §5.6). Null means no limit. */
data class DeviceLimits(
    val maxChannels: Int? = null,
    val maxZones: Int? = null,
    val maxChannelsPerZone: Int? = null,
    val maxScanLists: Int? = null,
    val maxChannelsPerScanList: Int? = null,
    val maxRxGroupLists: Int? = null,
    val maxTalkgroupsPerRxGroupList: Int? = null,
    val maxTalkgroups: Int? = null,
    val maxContacts: Int? = null,
    val channelNameLength: Int? = null,
    val zoneNameLength: Int? = null,
    val scanListNameLength: Int? = null,
    val rxGroupListNameLength: Int? = null,
    val talkgroupNameLength: Int? = null,
) {
    init {
        val notPositive = listOf(
            maxChannels, maxZones, maxChannelsPerZone, maxScanLists, maxChannelsPerScanList, maxRxGroupLists,
            maxTalkgroupsPerRxGroupList, maxTalkgroups, maxContacts, channelNameLength, zoneNameLength,
            scanListNameLength, rxGroupListNameLength, talkgroupNameLength,
        ).filterNotNull().filter { it <= 0 }
        require(notPositive.isEmpty()) { "device limits must be positive" }
    }

    companion object {
        val NONE = DeviceLimits()
    }
}
