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

package io.brulejr.contacts

import com.sun.net.httpserver.HttpServer
import io.brulejr.plugin.PluginDatafill
import io.brulejr.plugin.PluginService
import io.brulejr.pluginapi.PluginDescriptor
import io.brulejr.pluginapi.PluginKind
import io.brulejr.pluginapi.ir.PrivateContact
import io.brulejr.pluginapi.report.ReportEntry
import io.brulejr.pluginapi.source.ContactDownload
import io.brulejr.pluginapi.source.ContactFilter
import io.brulejr.pluginapi.source.ContactSourcePlugin
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.http.HttpClient
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Step 2a: the contact cache against a recorded response from a local server: download, cache
 * hit, stale fallback and no file (ADR-0003, ADR-0025). Made-up contacts only.
 */
class ContactsServiceTest {

    @TempDir
    lateinit var cacheDir: Path

    private val requests = AtomicInteger()
    private val userAgents = CopyOnWriteArrayList<String>()

    @Volatile
    private var status = 200

    @Volatile
    private var body = "1234501,N0CALL\n1234502,N1CALL\nbad\n"

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/users.csv") { exchange ->
            requests.incrementAndGet()
            userAgents += exchange.requestHeaders.getFirst("User-Agent")
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        executor = Executors.newSingleThreadExecutor()
        start()
    }

    private val clock = MutableClock(Instant.parse("2026-12-11T12:00:00Z"))

    /** Reads `id,callsign` lines; anything else is skipped. */
    private val plugin = object : ContactSourcePlugin {
        override val descriptor = PluginDescriptor("contacts-test", "1.0", PluginKind.CONTACT_SOURCE, "Test contacts", "Made-up contacts for the cache tests")
        override val download = ContactDownload("http://127.0.0.1:${server.address.port}/users.csv", "test-users.csv")
        override fun read(input: InputStream, filter: ContactFilter, skipped: (String) -> Unit): Sequence<PrivateContact> =
            input.bufferedReader().lineSequence().mapNotNull { line ->
                val parts = line.split(",")
                if (parts.size == 2) PrivateContact(parts[0].toInt(), parts[1]) else null.also { skipped("'$line'") }
            }
    }

    private val service by lazy {
        ContactsService(
            PluginService(listOf(plugin), PluginDatafill()),
            HttpClient.newHttpClient(),
            ContactsDatafill(cacheDir = cacheDir, cacheTtl = Duration.ofHours(6), contactUrl = "https://example.test/project"),
            clock,
            ContactsConfiguration.userAgent("https://example.test/project"),
        )
    }

    private val report = CopyOnWriteArrayList<ReportEntry>()

    @AfterEach
    fun stop() = server.stop(0)

    private fun callsigns(): List<String> =
        service.stream("contacts-test", ContactFilter(), { report += it }) { contacts -> contacts.map { it.callsign }.toList() }

    @Test
    fun `the first use downloads, with the User-Agent naming the app and its contact`() {
        callsigns() shouldContainExactly listOf("N0CALL", "N1CALL")

        requests.get() shouldBe 1
        userAgents.single() shouldStartWith "dmr-codeplug-generator/"
        userAgents.single() shouldContain "(+https://example.test/project)"
        Files.readString(cacheDir.resolve("test-users.csv")) shouldBe body
        report.map { it.code } shouldContainExactly listOf("CONTACTS_SKIPPED")
        Files.list(cacheDir).use { files -> files.map { it.fileName.toString() }.toList() } shouldContainExactly listOf("test-users.csv")
    }

    @Test
    fun `a fresh cached file is used without downloading again`() {
        callsigns()
        body = "1234509,N9CALL\n"
        clock.advance(Duration.ofHours(5))

        callsigns() shouldContainExactly listOf("N0CALL", "N1CALL")

        requests.get() shouldBe 1
        service.status().single().fresh shouldBe true
    }

    @Test
    fun `an expired cached file is downloaded again`() {
        callsigns()
        body = "1234509,N9CALL\n"
        clock.advance(Duration.ofHours(7))

        callsigns() shouldContainExactly listOf("N9CALL")

        requests.get() shouldBe 2
    }

    @Test
    fun `when the download fails the stale copy is used with a warning`() {
        callsigns()
        report.clear()
        status = 503
        clock.advance(Duration.ofHours(7))

        callsigns() shouldContainExactly listOf("N0CALL", "N1CALL")

        requests.get() shouldBe 2
        val warning = report.first { it.code == "CONTACTS_STALE" }
        warning.detail!! shouldContain "HTTP 503"
        val status = service.status().single()
        status.fresh shouldBe false
        status.lastError!! shouldContain "HTTP 503"
        Files.list(cacheDir).use { files -> files.count() } shouldBe 1
    }

    @Test
    fun `with no cached file a failed download makes the list unavailable`() {
        status = 429
        body = ""

        val e = shouldThrow<ContactsUnavailableException> { callsigns() }

        e.message!! shouldContain "HTTP 429"
        requests.get() shouldBe 1
        service.status().single().present shouldBe false
        Files.list(cacheDir).use { files -> files.toList() }.shouldBeEmpty()
    }

    @Test
    fun `a count reads only a cached file, never downloading, and is kept until the file changes`() {
        service.count("contacts-test", emptySet(), emptySet()) shouldBe null
        requests.get() shouldBe 0
        Files.list(cacheDir).use { files -> files.toList() }.shouldBeEmpty()

        callsigns()
        val file = cacheDir.resolve("test-users.csv")
        val first = service.count("contacts-test", emptySet(), emptySet())!!
        first.matching shouldBe 2
        first.downloadedAt shouldBe clock.instant()

        // Rewritten with the same time, the kept count stands; with a new time, it is counted again.
        val time = Files.getLastModifiedTime(file)
        Files.writeString(file, "1234501,N0CALL\n1234502,N1CALL\n1234503,N2CALL\n")
        Files.setLastModifiedTime(file, time)
        service.count("contacts-test", emptySet(), emptySet())!!.matching shouldBe 2
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.from(clock.instant().plusSeconds(60)))
        service.count("contacts-test", emptySet(), emptySet())!!.matching shouldBe 3
        requests.get() shouldBe 1
        shouldThrow<NoSuchElementException> { service.count("nope", emptySet(), emptySet()) }
    }

    @Test
    fun `an unknown contact source is refused`() {
        shouldThrow<NoSuchElementException> { service.stream("nope", ContactFilter(), {}) { it.count() } }
    }

    /** A clock the test moves forward. */
    private class MutableClock(@Volatile var now: Instant) : Clock() {
        fun advance(by: Duration) { now = now.plus(by) }
        override fun instant(): Instant = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?): Clock = this
    }
}
