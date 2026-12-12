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
import io.brulejr.pluginapi.ir.Channel
import io.brulejr.pluginapi.ir.CodeplugIR
import io.brulejr.pluginapi.ir.DigitalChannel
import io.brulejr.pluginapi.ir.RadioSettings
import io.brulejr.pluginapi.ir.RxGroupList
import io.brulejr.pluginapi.ir.ScanList
import io.brulejr.pluginapi.ir.TalkgroupContact
import io.brulejr.pluginapi.ir.Zone
import io.brulejr.pluginapi.radio.Bandwidth
import io.brulejr.pluginapi.radio.Power
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.report.Severity
import io.brulejr.pluginapi.target.DeviceFeature
import io.brulejr.pluginapi.target.DeviceLimits
import io.brulejr.pluginapi.target.DeviceProfile
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** Step 4a: each of the fit's rules (ADR-0029), and that a fitted codeplug is always within its profile. */
class DeviceFitterTest {

    private val settings = RadioSettings("N0CALL", 1234567)
    private val all = setOf(DeviceFeature.ANALOG, DeviceFeature.DMR, DeviceFeature.DUAL_TIMESLOT)

    private fun tg(n: Int) = TalkgroupContact("tg-$n", "Talkgroup $n", n)

    private fun dmr(id: String, tg: Int = 1, ts: Timeslot = Timeslot.TS1, list: String? = null, scan: String? = null, name: String = id) =
        DigitalChannel(id, name, 442_000_000, 447_000_000, Power.HIGH, 1, ts, "tg-$tg", list, scan)

    private fun fm(id: String, scan: String? = null, name: String = id) =
        AnalogChannel(id, name, 146_940_000, 146_340_000, Power.HIGH, Bandwidth.WIDE, scanListId = scan)

    private fun fit(ir: CodeplugIR, limits: DeviceLimits = DeviceLimits.NONE, features: Set<DeviceFeature> = all) =
        DeviceFitter(DeviceProfile("test", "Test radio", limits, features)).fit(ir)

    private fun codes(result: FitResult) = result.report.map { it.code }

    @Test
    fun `a codeplug within the profile comes out unchanged, with nothing to report`() {
        val ir = CodeplugIR(
            settings, listOf(dmr("a", list = "l"), fm("b")), listOf(Zone("z", "Zone", listOf("a", "b"))),
            rxGroupLists = listOf(RxGroupList("l", "List", listOf("tg-1"))), talkgroups = listOf(tg(1)),
        )
        val result = fit(ir, DeviceLimits(maxChannels = 2, channelNameLength = 16, maxChannelsPerZone = 2))
        result.ir shouldBe ir
        result.report.shouldBeEmpty()
    }

    @Test
    fun `channels of a mode or timeslot the radio lacks are dropped`() {
        val ir = CodeplugIR(settings, listOf(fm("fm"), dmr("ts1"), dmr("ts2", ts = Timeslot.TS2)), talkgroups = listOf(tg(1)))
        fit(ir, features = setOf(DeviceFeature.DMR, DeviceFeature.DUAL_TIMESLOT)).let {
            it.ir.channels.map(Channel::id) shouldContainExactly listOf("ts1", "ts2")
            codes(it) shouldContainExactly listOf("FIT_MODE")
        }
        fit(ir, features = setOf(DeviceFeature.ANALOG, DeviceFeature.DMR)).let {
            it.ir.channels.map(Channel::id) shouldContainExactly listOf("fm", "ts1")
            codes(it) shouldContainExactly listOf("FIT_TIMESLOT")
            it.report.single().severity shouldBe Severity.WARN
        }
    }

    @Test
    fun `channels past the limit are dropped in IR order, and leave the zones`() {
        val ir = CodeplugIR(settings, (1..5).map { fm("c$it") }, listOf(Zone("z", "Zone", listOf("c5", "c1", "c4"))))
        val result = fit(ir, DeviceLimits(maxChannels = 3))
        result.ir.channels.map(Channel::id) shouldContainExactly listOf("c1", "c2", "c3")
        result.ir.zones.single().channelIds shouldContainExactly listOf("c1")
        codes(result) shouldContainExactly listOf("FIT_CHANNELS", "FIT_CHANNELS")
        result.report.map { it.subject } shouldContainExactly listOf("c4", "c5")
    }

    @Test
    fun `the most used talkgroups are kept, and channels and lists lose the rest`() {
        val channels = listOf(dmr("a", 1, list = "l"), dmr("b", 2), dmr("c", 2, ts = Timeslot.TS2), dmr("d", 3), dmr("e", 3, ts = Timeslot.TS2), dmr("f", 2, list = "l"))
        val ir = CodeplugIR(settings, channels, rxGroupLists = listOf(RxGroupList("l", "List", listOf("tg-1", "tg-2"))), talkgroups = listOf(tg(1), tg(2), tg(3)))
        val result = fit(ir, DeviceLimits(maxTalkgroups = 2))
        result.ir.talkgroups.map { it.number } shouldContainExactly listOf(2, 3)
        result.ir.channels.map(Channel::id) shouldContainExactly listOf("b", "c", "d", "e", "f")
        result.ir.rxGroupLists.single().talkgroupIds shouldContainExactly listOf("tg-2")
        codes(result) shouldContainExactly listOf("FIT_TALKGROUPS", "FIT_TALKGROUPS")
    }

    @Test
    fun `RX group lists are cut to length and count, and their channels keep none`() {
        val ir = CodeplugIR(
            settings, listOf(dmr("a", 1, list = "big"), dmr("b", 2, list = "small"), dmr("c", 3, list = "extra")),
            rxGroupLists = listOf(
                RxGroupList("big", "Big", listOf("tg-1", "tg-2", "tg-3")),
                RxGroupList("small", "Small", listOf("tg-2")),
                RxGroupList("extra", "Extra", listOf("tg-3")),
            ),
            talkgroups = listOf(tg(1), tg(2), tg(3)),
        )
        val result = fit(ir, DeviceLimits(maxTalkgroupsPerRxGroupList = 2, maxRxGroupLists = 2))
        result.ir.rxGroupLists.map { it.id to it.talkgroupIds } shouldContainExactly listOf("big" to listOf("tg-1", "tg-2"), "small" to listOf("tg-2"))
        (result.ir.channels.last() as DigitalChannel).rxGroupListId shouldBe null
        codes(result) shouldContainExactly listOf("FIT_RX_GROUP_LIST", "FIT_RX_GROUP_LISTS")
    }

    @Test
    fun `over-full zones are split into numbered parts, and zones past the limit are dropped`() {
        val ir = CodeplugIR(
            settings, (1..7).map { fm("c$it") },
            listOf(Zone("z", "Sampleton Hilltop", (1..5).map { "c$it" }), Zone("y", "Other", listOf("c6")), Zone("x", "Last", listOf("c7"))),
        )
        val result = fit(ir, DeviceLimits(maxChannelsPerZone = 2, maxZones = 3, zoneNameLength = 10))
        result.ir.zones.map { it.id to it.channelIds } shouldContainExactly listOf(
            "z-1" to listOf("c1", "c2"), "z-2" to listOf("c3", "c4"), "z-3" to listOf("c5"),
        )
        result.ir.zones.map { it.name } shouldContainExactly listOf("SmpHlltp 1", "SmpHlltp 2", "SmpHlltp 3")
        result.ir.channels.size shouldBe 7
        codes(result) shouldContainExactly listOf("FIT_ZONE_SPLIT", "FIT_ZONES", "FIT_ZONES")
    }

    @Test
    fun `over-full scan lists are split, each channel scans its part, and lists past the limit go`() {
        val channels = (1..5).map { fm("c$it", scan = "s") } + fm("c6", scan = "t")
        val ir = CodeplugIR(settings, channels, scanLists = listOf(ScanList("s", "Scan", (1..5).map { "c$it" }), ScanList("t", "Other", listOf("c6"))))
        val result = fit(ir, DeviceLimits(maxChannelsPerScanList = 2, maxScanLists = 3))
        result.ir.scanLists.map { it.id } shouldContainExactly listOf("s-1", "s-2", "s-3")
        result.ir.channels.map { it.scanListId } shouldContainExactly listOf("s-1", "s-1", "s-2", "s-2", "s-3", null)
        codes(result) shouldContainExactly listOf("FIT_SCAN_LIST_SPLIT", "FIT_SCAN_LISTS")
    }

    @Test
    fun `long names are shortened, and zone and talkgroup names stay unique`() {
        val ir = CodeplugIR(
            settings, listOf(dmr("a", 1, name = "Sampleton Hilltop Local"), dmr("b", 2, name = "Short")),
            listOf(Zone("z1", "Sampleton North", listOf("a")), Zone("z2", "Sampleton Nrth", listOf("b"))),
            talkgroups = listOf(tg(1), tg(2)),
        )
        val result = fit(ir, DeviceLimits(channelNameLength = 12, zoneNameLength = 12))
        result.ir.channels.map { it.name } shouldContainExactly listOf("Smp Hll Lcl", "Short")
        result.ir.zones.map { it.name } shouldContainExactly listOf("Smpltn Nrth", "Smp Nrth~2")
        result.report.all { it.code == "FIT_NAME" && it.severity == Severity.INFO } shouldBe true
        result.report.first().detail!! shouldContain "12 characters"
    }

    @Test
    fun `a fitted codeplug is always within its profile`() {
        val random = Random(29)
        repeat(200) {
            val talkgroups = (1..random.nextInt(1, 12)).map(::tg)
            val lists = (1..random.nextInt(0, 5)).map { n -> RxGroupList("l$n", "List number $n", talkgroups.shuffled(random).take(random.nextInt(1, talkgroups.size + 1)).map { it.id }) }
            val scans = (1..random.nextInt(0, 4)).map { n -> "s$n" }
            val channels = (1..random.nextInt(0, 40)).map { n ->
                val scan = scans.randomOrNull(random)
                if (random.nextBoolean()) {
                    fm("c$n", scan, name = "Analog channel number $n")
                } else {
                    dmr("c$n", talkgroups.random(random).number, if (random.nextBoolean()) Timeslot.TS1 else Timeslot.TS2, lists.randomOrNull(random)?.id, scan, "Digital channel number $n")
                }
            }
            val ids = channels.map(Channel::id)
            val ir = CodeplugIR(
                settings, channels,
                (1..random.nextInt(0, 6)).map { n -> Zone("z$n", "Zone named $n", ids.shuffled(random).take(random.nextInt(0, ids.size + 1))) },
                scans.map { s -> ScanList(s, "Scan list $s", channels.filter { it.scanListId == s }.map(Channel::id)) },
                lists, talkgroups,
            )
            val limits = DeviceLimits(
                maxChannels = random.nextInt(1, 30), maxZones = random.nextInt(1, 6), maxChannelsPerZone = random.nextInt(1, 10),
                maxScanLists = random.nextInt(1, 5), maxChannelsPerScanList = random.nextInt(1, 8), maxRxGroupLists = random.nextInt(1, 4),
                maxTalkgroupsPerRxGroupList = random.nextInt(1, 5), maxTalkgroups = random.nextInt(1, 10),
                channelNameLength = random.nextInt(3, 16), zoneNameLength = random.nextInt(4, 16), scanListNameLength = random.nextInt(4, 12),
                rxGroupListNameLength = random.nextInt(4, 12), talkgroupNameLength = random.nextInt(3, 16),
            )
            val features = if (random.nextBoolean()) all else setOf(DeviceFeature.ANALOG, DeviceFeature.DMR)
            val out = fit(ir, limits, features).ir
            withinProfile(out, limits, features)
        }
    }

    private fun withinProfile(ir: CodeplugIR, limits: DeviceLimits, features: Set<DeviceFeature>) {
        (ir.channels.size <= limits.maxChannels!!) shouldBe true
        (ir.zones.size <= limits.maxZones!!) shouldBe true
        ir.zones.forEach { (it.channelIds.size <= limits.maxChannelsPerZone!!) shouldBe true; (it.name.length <= limits.zoneNameLength!!) shouldBe true }
        (ir.scanLists.size <= limits.maxScanLists!!) shouldBe true
        ir.scanLists.forEach { (it.channelIds.size <= limits.maxChannelsPerScanList!!) shouldBe true; (it.name.length <= limits.scanListNameLength!!) shouldBe true }
        (ir.rxGroupLists.size <= limits.maxRxGroupLists!!) shouldBe true
        ir.rxGroupLists.forEach { (it.talkgroupIds.size in 1..limits.maxTalkgroupsPerRxGroupList!!) shouldBe true; (it.name.length <= limits.rxGroupListNameLength!!) shouldBe true }
        (ir.talkgroups.size <= limits.maxTalkgroups!!) shouldBe true
        ir.talkgroups.forEach { (it.name.length <= limits.talkgroupNameLength!!) shouldBe true }
        ir.channels.forEach { (it.name.length <= limits.channelNameLength!!) shouldBe true }
        if (DeviceFeature.DUAL_TIMESLOT !in features) ir.channels.filterIsInstance<DigitalChannel>().none { it.timeslot == Timeslot.TS2 } shouldBe true
        listOf(ir.zones.map { it.name }, ir.scanLists.map { it.name }, ir.rxGroupLists.map { it.name }, ir.talkgroups.map { it.name }).forEach { names ->
            names.map { it.lowercase() }.distinct().size shouldBe names.size
        }
    }
}
