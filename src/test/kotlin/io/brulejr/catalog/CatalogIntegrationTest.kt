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
import io.brulejr.pluginapi.radio.GeoPoint
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.SimplexMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.source.SourceBatch
import io.brulejr.pluginapi.source.SourceRepeater
import io.brulejr.pluginapi.source.SourceSimplex
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Step 1b against PostgreSQL: merging into the pool (PLAN.md §6.2, ADR-0012). Each test uses
 * its own accounts, sources and frequencies, so tests sharing the database do not meet.
 */
@SpringBootTest
@Import(TestcontainersConfiguration::class)
class CatalogIntegrationTest(
    @Autowired private val catalog: CatalogService,
    @Autowired private val ingestRepository: IngestRepository,
    @Autowired private val accountService: AccountService,
    @Autowired private val transactions: TransactionTemplate,
) {

    private fun account(): Long =
        accountService.recordLogin(LoginIdentity("test", UUID.randomUUID().toString(), "tester", null, admin = false)).id!!

    private fun source(owner: Long?, priority: Int = 0, name: String = "Source ${UUID.randomUUID()}"): Long =
        ingestRepository.insertSource("source-csv-import", name, owner, priority, emptyMap(), null, Instant.now())

    private fun merge(sourceId: Long, owner: Long?, batch: SourceBatch, snapshot: Boolean = true): MergeResult {
        val runId = ingestRepository.insertRun(sourceId, if (snapshot) RunTrigger.UPLOAD else RunTrigger.MANUAL, null, null, Instant.now())
        return transactions.execute { catalog.merge(batch, BatchOrigin(sourceId, owner, runId, snapshot)) }!!
    }

    private fun repeater(
        key: String,
        rxHz: Long,
        callsign: String? = "N0CALL",
        name: String = "Hilltop",
        location: GeoPoint? = null,
        city: String? = null,
    ) = SourceRepeater(key, callsign, name, rxHz, rxHz + 5_000_000, RepeaterMode.DMR, colorCode = 1, location = location, city = city)

    private fun visible(viewer: Long, rxHz: Long, retired: Boolean = false): List<RepeaterSummary> =
        catalog.repeaters(viewer, PoolFilter(includeRetired = retired)).rows.filter { it.rxHz == rxHz }

    @Test
    fun `a re-import updates its records and does not duplicate them`() {
        val owner = account()
        val src = source(owner)
        val rx = freq()
        merge(src, owner, SourceBatch(repeaters = listOf(repeater("a", rx, name = "Old name"))))
            .counts["repeatersNew"] shouldBe 1

        val again = merge(src, owner, SourceBatch(repeaters = listOf(repeater("a", rx, name = "New name"))))

        again.counts["repeatersNew"] shouldBe 0
        val rows = visible(owner, rx)
        rows shouldHaveSize 1
        rows.single().name shouldBe "New name"
        catalog.repeater(owner, rows.single().id)!!.provenance shouldHaveSize 1
    }

    @Test
    fun `an upload retires what it lacks at once, and a record that returns is active again`() {
        val owner = account()
        val src = source(owner)
        val (rxA, rxB) = freq() to freq()
        merge(src, owner, SourceBatch(repeaters = listOf(repeater("a", rxA), repeater("b", rxB))))

        merge(src, owner, SourceBatch(repeaters = listOf(repeater("a", rxA)))).counts["repeatersRetired"] shouldBe 1
        visible(owner, rxB).shouldBeEmpty()
        visible(owner, rxB, retired = true).single().retired shouldBe true

        merge(src, owner, SourceBatch(repeaters = listOf(repeater("a", rxA), repeater("b", rxB))))
        visible(owner, rxB).single().retired shouldBe false
    }

    @Test
    fun `a feed keeps a missing record until it has missed three runs`() {
        val owner = account()
        val src = source(owner)
        val (rxA, rxB) = freq() to freq()
        merge(src, owner, SourceBatch(repeaters = listOf(repeater("a", rxA), repeater("b", rxB))), snapshot = false)
        val onlyA = SourceBatch(repeaters = listOf(repeater("a", rxA)))

        merge(src, owner, onlyA, snapshot = false)
        merge(src, owner, onlyA, snapshot = false)
        visible(owner, rxB) shouldHaveSize 1

        merge(src, owner, onlyA, snapshot = false).counts["repeatersRetired"] shouldBe 1
        visible(owner, rxB).shouldBeEmpty()
    }

    @Test
    fun `two sources reporting one repeater merge into one row, the higher priority's values winning`() {
        val owner = account()
        val low = source(owner, priority = 0, name = "A low source")
        val high = source(owner, priority = 10, name = "Z high source")
        val rx = freq()
        merge(low, owner, SourceBatch(repeaters = listOf(repeater("x", rx, name = "Low name", city = "Testville"))))

        val result = merge(high, owner, SourceBatch(repeaters = listOf(repeater("y", rx, callsign = "n0call", name = "High name"))))

        val row = visible(owner, rx).single()
        row.name shouldBe "High name"
        row.city shouldBe "Testville"
        row.sources shouldBe 2
        row.sourceNames shouldContainExactly listOf("Z high source", "A low source")
        result.warnings.single() shouldContain "name differs"
        catalog.repeater(owner, row.id)!!.conflicts.map { it.field } shouldContainExactly listOf("name")
    }

    @Test
    fun `when the winning source stops reporting a repeater, the other source's values take over`() {
        val owner = account()
        val low = source(owner, priority = 0)
        val high = source(owner, priority = 10)
        val rx = freq()
        merge(low, owner, SourceBatch(repeaters = listOf(repeater("x", rx, name = "Low name"))))
        merge(high, owner, SourceBatch(repeaters = listOf(repeater("y", rx, name = "High name"))))

        merge(high, owner, SourceBatch(repeaters = listOf(repeater("other", freq()))))

        visible(owner, rx).single().name shouldBe "Low name"
    }

    @Test
    fun `different callsigns merge within the match radius and not beyond it`() {
        val owner = account()
        val (a, b) = source(owner) to source(owner)
        val (rxNear, rxFar) = freq() to freq()
        val here = GeoPoint(42.0, -71.0)
        merge(a, owner, SourceBatch(repeaters = listOf(repeater("n", rxNear, "N0CALL", location = here), repeater("f", rxFar, "N0CALL", location = here))))

        merge(
            b, owner,
            SourceBatch(
                repeaters = listOf(
                    repeater("n", rxNear, "N1CALL", location = GeoPoint(42.01, -71.0)), // about 1.1 km
                    repeater("f", rxFar, "N1CALL", location = GeoPoint(42.03, -71.0)), // about 3.3 km
                ),
            ),
        )

        visible(owner, rxNear) shouldHaveSize 1
        visible(owner, rxFar) shouldHaveSize 2
    }

    @Test
    fun `records without a callsign merge by position only`() {
        val owner = account()
        val (a, b) = source(owner) to source(owner)
        val (rxNear, rxUnplaced) = freq() to freq()
        val here = GeoPoint(42.0, -71.0)
        merge(a, owner, SourceBatch(repeaters = listOf(repeater("n", rxNear, null, location = here), repeater("u", rxUnplaced, null))))

        merge(b, owner, SourceBatch(repeaters = listOf(repeater("n", rxNear, "N1CALL", location = here), repeater("u", rxUnplaced, null))))

        visible(owner, rxNear).single().callsign shouldBe "N1CALL"
        visible(owner, rxUnplaced) shouldHaveSize 2
    }

    @Test
    fun `private records stay out of shared rows and out of other users' sight`() {
        val (alice, bob) = account() to account()
        val shared = source(null)
        val alicesOwn = source(alice)
        val rx = freq()
        merge(shared, null, SourceBatch(repeaters = listOf(repeater("s", rx, name = "Shared"))))
        merge(alicesOwn, alice, SourceBatch(repeaters = listOf(repeater("p", rx, name = "Alice's"))))

        visible(alice, rx).map { it.name to it.owned }.toSet() shouldBe setOf("Shared" to false, "Alice's" to true)
        visible(bob, rx).map { it.name } shouldContainExactly listOf("Shared")
        val alicesRow = visible(alice, rx).single { it.owned }
        catalog.repeater(bob, alicesRow.id).shouldBeNull()
        catalog.repeater(alice, alicesRow.id).shouldNotBeNull()
    }

    @Test
    fun `each source keeps its own talkgroup plan, replaced by its next run`() {
        val owner = account()
        val (a, b) = source(owner, priority = 1) to source(owner)
        val rx = freq()
        val rep = repeater("r", rx)
        fun plan(vararg tgs: Int) = tgs.map { SourceTalkgroupAssignment("r", "BrandMeister", it, Timeslot.TS1) }
        merge(a, owner, SourceBatch(listOf(rep), talkgroups = listOf(SourceTalkgroup("BrandMeister", 91, "Worldwide")), assignments = plan(91, 3100)))
        merge(b, owner, SourceBatch(listOf(rep), assignments = plan(9)))

        merge(a, owner, SourceBatch(listOf(rep), assignments = plan(91)))

        val detail = catalog.repeater(owner, visible(owner, rx).single().id)!!
        detail.plans.map { it.number to it.name } shouldContainExactly listOf(91 to "Worldwide", 9 to null)
    }

    @Test
    fun `deleting a source re-merges what it touched and removes what only it reported`() {
        val owner = account()
        val (a, b) = source(owner, priority = 10) to source(owner)
        val (rxBoth, rxOnlyA) = freq() to freq()
        merge(a, owner, SourceBatch(repeaters = listOf(repeater("both", rxBoth, name = "From A"), repeater("only", rxOnlyA))))
        merge(b, owner, SourceBatch(repeaters = listOf(repeater("both", rxBoth, name = "From B"))))

        transactions.executeWithoutResult {
            val rows = catalog.rowsOf(a)
            ingestRepository.deleteSource(a)
            catalog.recompute(rows)
        }

        visible(owner, rxBoth).single().name shouldBe "From B"
        visible(owner, rxOnlyA, retired = true).shouldBeEmpty()
    }

    @Test
    fun `simplex channels merge on frequency, mode and name`() {
        val owner = account()
        val (a, b) = source(owner) to source(owner)
        val f = freq()
        merge(a, owner, SourceBatch(simplex = listOf(SourceSimplex("s", "Calling", f, SimplexMode.FM))))
        merge(b, owner, SourceBatch(simplex = listOf(SourceSimplex("t", "calling", f, SimplexMode.FM), SourceSimplex("u", "Other", f, SimplexMode.FM))))

        catalog.simplex(owner, PoolFilter()).rows.filter { it.freqHz == f }.map { it.sources }.sorted() shouldContainExactly listOf(1, 2)
    }

    private companion object {
        private val next = AtomicLong(430_000_000)

        /** A frequency no other test uses. */
        fun freq(): Long = next.addAndGet(12_500)
    }
}
