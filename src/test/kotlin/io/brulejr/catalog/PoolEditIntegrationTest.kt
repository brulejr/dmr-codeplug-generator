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

package io.brulejr.catalog

import io.brulejr.TestcontainersConfiguration
import io.brulejr.account.AccountService
import io.brulejr.account.LoginIdentity
import io.brulejr.ingest.IngestRepository
import io.brulejr.ingest.RunTrigger
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceRepeater
import io.brulejr.pluginapi.source.SourceSimplex
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Pool editing (ADR-0022) against PostgreSQL: the edit layer over merged rows. */
@SpringBootTest
@Import(TestcontainersConfiguration::class)
class PoolEditIntegrationTest(
    @Autowired private val catalog: CatalogService,
    @Autowired private val editor: PoolEditService,
    @Autowired private val ingestRepository: IngestRepository,
    @Autowired private val accountService: AccountService,
    @Autowired private val transactions: TransactionTemplate,
) {

    private fun account(): Long =
        accountService.recordLogin(LoginIdentity("test", UUID.randomUUID().toString(), "tester", null, admin = false)).id!!

    private fun source(owner: Long?, priority: Int = 0): Long =
        ingestRepository.insertSource("source-csv-import", "Source ${UUID.randomUUID()}", owner, priority, emptyMap(), null, Instant.now())

    private fun merge(sourceId: Long, owner: Long?, batch: SourceBatch) {
        val runId = ingestRepository.insertRun(sourceId, RunTrigger.UPLOAD, null, null, Instant.now())
        transactions.execute { catalog.merge(batch, BatchOrigin(sourceId, owner, runId, snapshot = true)) }
    }

    private fun repeater(rxHz: Long, name: String = "Hilltop", callsign: String? = null, city: String? = "Sampleton") =
        SourceRepeater("r", callsign, name, rxHz, rxHz - 5_000_000, RepeaterMode.DMR, colorCode = 1, city = city)

    private fun plan(vararg tgs: Int) = tgs.map { SourceTalkgroupAssignment("r", "BrandMeister", it, Timeslot.TS2) }

    private fun freq(): Long = next.addAndGet(12_500)

    private fun idOf(viewer: Long, rxHz: Long, filter: PoolFilter = PoolFilter(includeHidden = true)): Long =
        catalog.repeaters(viewer, filter).rows.single { it.rxHz == rxHz }.id

    @Test
    fun `an edit survives a re-import of its source`() {
        val owner = account()
        val src = source(owner)
        val rx = freq()
        merge(src, owner, SourceBatch(repeaters = listOf(repeater(rx))))
        val id = idOf(owner, rx)

        editor.editRepeater(owner, id, mapOf("callsign" to "n0call", "colorCode" to "5", "txTone" to "110.9"))
        merge(src, owner, SourceBatch(repeaters = listOf(repeater(rx, name = "Hilltop renamed"))))

        val detail = catalog.repeater(owner, id)!!
        detail.fields.callsign shouldBe "N0CALL"
        detail.fields.colorCode shouldBe 5
        detail.fields.txTone shouldBe "C1109"
        detail.fields.name shouldBe "Hilltop renamed"
        detail.merged.callsign.shouldBeNull()
        detail.merged.colorCode shouldBe 1
        val row = catalog.repeaters(owner, PoolFilter(q = "n0call")).rows.single { it.rxHz == rx }
        row.id shouldBe id
        row.callsign shouldBe "N0CALL"
        row.colorCode shouldBe 5
        row.edited shouldBe true
    }

    @Test
    fun `edits are private to their user, also on shared rows`() {
        val (alice, bob) = account() to account()
        val rx = freq()
        merge(source(null), null, SourceBatch(repeaters = listOf(repeater(rx, callsign = "N0SHR"))))
        val id = idOf(alice, rx)

        editor.editRepeater(alice, id, mapOf("callsign" to "N0ALC", "city" to ""))
        editor.hideRepeater(alice, id, hidden = true)

        catalog.repeater(alice, id)!!.fields.callsign shouldBe "N0ALC"
        catalog.repeater(alice, id)!!.fields.city.shouldBeNull()
        catalog.repeater(bob, id)!!.fields.callsign shouldBe "N0SHR"
        catalog.repeater(bob, id)!!.fields.city shouldBe "Sampleton"
        catalog.repeaters(alice, PoolFilter()).rows.filter { it.rxHz == rx }.shouldBeEmpty()
        catalog.repeaters(alice, PoolFilter(includeHidden = true)).rows.single { it.rxHz == rx }.hidden shouldBe true
        catalog.repeaters(bob, PoolFilter()).rows.single { it.rxHz == rx }.let {
            it.callsign shouldBe "N0SHR"
            it.edited shouldBe false
        }
    }

    @Test
    fun `undo restores the merged value, and editing back to it drops the edit`() {
        val owner = account()
        val rx = freq()
        merge(source(owner), owner, SourceBatch(repeaters = listOf(repeater(rx))))
        val id = idOf(owner, rx)

        editor.editRepeater(owner, id, mapOf("name" to "My name", "city" to "Testville"))
        editor.undoRepeater(owner, id, "name").let {
            it.fields.name shouldBe "Hilltop"
            it.edits.keys shouldContainExactly setOf("city")
        }
        editor.editRepeater(owner, id, mapOf("city" to "Sampleton")).edits.keys.shouldBeEmpty()
        catalog.repeaters(owner, PoolFilter()).rows.single { it.rxHz == rx }.edited shouldBe false
    }

    @Test
    fun `bad edits are refused, all at once`() {
        val owner = account()
        val rx = freq()
        merge(source(owner), owner, SourceBatch(repeaters = listOf(repeater(rx))))
        val id = idOf(owner, rx)

        val errors = shouldThrow<PoolEditException> {
            editor.editRepeater(owner, id, mapOf("colorCode" to "16", "rxTone" to "x", "rxHz" to "1", "name" to ""))
        }.errors
        errors.keys shouldContainExactly setOf("colorCode", "rxTone", "rxHz", "name")
        shouldThrow<PoolEditException> { editor.editRepeater(owner, id, mapOf("lat" to "44.5")) }.errors shouldContainKey "lon"
        catalog.repeater(owner, id)!!.edits.keys.shouldBeEmpty()
        shouldThrow<NoSuchElementException> { editor.editRepeater(account(), id, mapOf("name" to "Mine")) }
    }

    @Test
    fun `an edited plan is the user's own, kept apart from the sources' plans`() {
        val owner = account()
        val src = source(owner)
        val rx = freq()
        merge(src, owner, SourceBatch(repeaters = listOf(repeater(rx)), assignments = plan(9, 3150)))
        val id = idOf(owner, rx)
        catalog.repeater(owner, id)!!.plan.map { it.number } shouldContainExactly listOf(9, 3150)

        editor.removeFromPlan(owner, id, 2, catalog.repeater(owner, id)!!.plan.first { it.number == 3150 }.talkgroupId!!)
        editor.addToPlan(owner, id, PlanInput(1, "BrandMeister", 91, "Worldwide"))
        merge(src, owner, SourceBatch(repeaters = listOf(repeater(rx)), assignments = plan(9, 3150, 8)))

        val detail = catalog.repeater(owner, id)!!
        detail.planEdited shouldBe true
        detail.plan.map { "TS${it.timeslot} ${it.number}" } shouldContainExactly listOf("TS1 91", "TS2 9")
        detail.plans.map { it.number }.sorted() shouldContainExactly listOf(8, 9, 3150)
        shouldThrow<PoolEditException> { editor.addToPlan(owner, id, PlanInput(1, "brandmeister", 91)) }
        shouldThrow<PoolEditException> { editor.addToPlan(owner, id, PlanInput(3, "BrandMeister", 0)) }.errors.keys shouldContainExactly
            setOf("plan.timeslot", "plan.number")

        editor.undoRepeater(owner, id, "plan").let {
            it.planEdited shouldBe false
            it.plan.map { e -> e.number }.sorted() shouldContainExactly listOf(8, 9, 3150)
        }
    }

    @Test
    fun `a repeater added by hand is private, never matched by an import, and can be deleted`() {
        val (owner, other) = account() to account()
        val rx = freq()
        val id = editor.addRepeater(
            owner,
            mapOf("rxMhz" to rx.toBigDecimal().movePointLeft(6).toPlainString(), "txMhz" to "443.575", "mode" to "dmr",
                "name" to "Hand made", "callsign" to "n0hnd", "colorCode" to "3"),
        )
        catalog.repeater(owner, id)!!.let {
            it.manual shouldBe true
            it.planEdited shouldBe true
            it.plan.shouldBeEmpty()
            it.fields.callsign shouldBe "N0HND"
            it.fields.txHz shouldBe 443_575_000L
        }
        catalog.repeater(other, id).shouldBeNull()

        editor.addToPlan(owner, id, PlanInput(2, "BrandMeister", 9, "Local")).plan shouldHaveSize 1
        editor.editRepeater(owner, id, mapOf("name" to "Renamed")).let {
            it.fields.name shouldBe "Renamed"
            it.merged.name shouldBe "Renamed"
            it.edits.keys.shouldBeEmpty()
        }
        val src = source(owner)
        merge(src, owner, SourceBatch(repeaters = listOf(SourceRepeater("r", "N0HND", "Imported", rx, 443_575_000, RepeaterMode.DMR, colorCode = 3))))
        catalog.repeaters(owner, PoolFilter()).rows.filter { it.rxHz == rx } shouldHaveSize 2

        val imported = catalog.repeaters(owner, PoolFilter()).rows.single { it.rxHz == rx && !it.manual }.id
        shouldThrow<PoolEditException> { editor.deleteRepeater(owner, imported) }
        editor.deleteRepeater(owner, id)
        catalog.repeater(owner, id).shouldBeNull()
        shouldThrow<PoolEditException> { editor.addRepeater(owner, mapOf("rxMhz" to "x", "mode" to "DMR", "name" to "No CC")) }.errors.keys shouldContainExactly
            setOf("rxMhz", "txMhz")
        shouldThrow<PoolEditException> {
            editor.addRepeater(owner, mapOf("rxMhz" to "448.1", "txMhz" to "443.1", "mode" to "DMR", "name" to "No CC"))
        }.errors.keys shouldContainExactly setOf("colorCode")
    }

    @Test
    fun `simplex channels are edited, hidden and added the same way`() {
        val owner = account()
        val src = source(owner)
        val mhz = freq()
        merge(src, owner, SourceBatch(simplex = listOf(SourceSimplex("s", "Calling", mhz, SimplexMode.FM))))
        val id = catalog.simplex(owner, PoolFilter()).rows.single { it.freqHz == mhz }.id

        editor.editSimplex(owner, id, mapOf("txTone" to "D023N", "name" to "My calling"))
        merge(src, owner, SourceBatch(simplex = listOf(SourceSimplex("s", "Calling", mhz, SimplexMode.FM))))
        catalog.simplexChannel(owner, id)!!.let {
            it.fields.name shouldBe "My calling"
            it.fields.txTone shouldBe "D023N"
            it.merged.name shouldBe "Calling"
        }
        catalog.simplex(owner, PoolFilter(q = "my calling")).rows.single { it.id == id }.edited shouldBe true
        editor.undoSimplex(owner, id, "name").fields.name shouldBe "Calling"
        editor.hideSimplex(owner, id, hidden = true)
        catalog.simplex(owner, PoolFilter()).rows.filter { it.id == id }.shouldBeEmpty()
        catalog.counts(owner).simplex shouldBe catalog.simplex(owner, PoolFilter()).rows.size.toLong()

        val added = editor.addSimplex(owner, mapOf("mhz" to "441.0", "mode" to "DMR", "name" to "DMR simplex", "colorCode" to "1"))
        catalog.simplexChannel(owner, added)!!.manual shouldBe true
        editor.deleteSimplex(owner, added)
        catalog.simplexChannel(owner, added).shouldBeNull()
    }

    private companion object {
        /** Distinct frequencies per test, away from the other tests' ranges. */
        val next = AtomicLong(1_240_000_000L)
    }
}
