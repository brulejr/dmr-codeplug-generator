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

package io.brulejr.plugins.source.nedecn

import io.brulejr.pluginapi.parameter.ParameterValues
import io.brulejr.pluginapi.radio.RepeaterMode
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.source.AssignmentKind
import io.brulejr.pluginapi.source.SourceContext
import io.brulejr.pluginapi.source.SourceHttp
import io.brulejr.pluginapi.source.SourceHttpException
import io.brulejr.pluginapi.source.SourceResponse
import io.brulejr.pluginapi.source.SourceTalkgroup
import io.brulejr.pluginapi.source.SourceTalkgroupAssignment
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.time.Instant

/** Made-up pages in the layout of nedecn.org's (ADR-0040): no copies of the site. */
class NedecnPluginTest {
    private val site = "https://nedecn.example.test"
    private val events = mutableListOf<String>()
    private val plugin = NedecnPlugin(NedecnDatafill(site = site), Pause { events += "pause ${it.seconds}s" })

    private fun resource(name: String) = javaClass.getResource("/$name")!!.readText()

    private val pages = mutableMapOf<String, Any>(
        "/robots.txt" to "User-agent: *\nDisallow: /wp-admin/\nAllow: /wp-admin/admin-ajax.php\n",
        "/home/repeaters/" to resource("index.html"),
        "/home/repeaters/vermont-repeaters/sampleton-n0call/" to resource("sampleton.html"),
        "/home/repeaters/vermont-repeaters/hilltop-n1call/" to resource("hilltop.html"),
        "/home/repeaters/vermont-repeaters/ridgeline-n5call/" to resource("ridgeline.html"),
        "/home/repeaters/new-hampshire-repeaters/elsewhere-n2call/" to 500,
    )

    private inner class Context(params: Map<String, Any> = emptyMap()) : SourceContext {
        val warnings = mutableListOf<String>()
        override val params = ParameterValues(params)
        override val upload = null
        override val lastSuccessfulRun: Instant? = null
        override val http = SourceHttp { uri, _ ->
            uri.host shouldBe "nedecn.example.test"
            events += "GET ${uri.path}"
            when (val page = pages[uri.path]) {
                is String -> SourceResponse(200, emptyMap(), ByteArrayInputStream(page.toByteArray()))
                is Int -> throw SourceHttpException("$uri answered $page", page)
                else -> throw SourceHttpException("$uri answered 404", 404)
            }
        }
        override fun warn(message: String, line: Int?) {
            warnings += message
        }
    }

    @Test
    fun `the index gives every repeater and the pages give their offsets and plans`() {
        val ctx = Context(mapOf(NedecnPlugin.PAUSE to 2L))

        val batch = plugin.fetch(ctx)

        batch.repeaters.map { it.nativeKey } shouldContainExactly listOf("9900001", "9900002", "9900003", "9900006", "9900005")
        val sampleton = batch.repeaters[0]
        sampleton.callsign shouldBe "N0CALL"
        sampleton.name shouldBe "Sampleton UHF DMR"
        sampleton.rxHz shouldBe 446_125_000L
        sampleton.txHz shouldBe 441_125_000L
        sampleton.mode shouldBe RepeaterMode.DMR
        sampleton.colorCode shouldBe 1
        sampleton.region shouldBe "VT"
        sampleton.country shouldBe "US"
        sampleton.network shouldBe "NEDECN"
        // Without a page of its own, the band's usual offset on the index's side.
        batch.repeaters[1].txHz shouldBe 144_630_000L
        batch.repeaters[2].txHz shouldBe 447_500_000L
        batch.repeaters[4].region shouldBe "NH"

        batch.assignments shouldContainExactly listOf(
            SourceTalkgroupAssignment("9900001", "NEDECN", 759, Timeslot.TS1, AssignmentKind.STATIC),
            SourceTalkgroupAssignment("9900001", "NEDECN", 9998, Timeslot.TS1, AssignmentKind.DYNAMIC),
            SourceTalkgroupAssignment("9900001", "NEDECN", 3172, Timeslot.TS1, AssignmentKind.STATIC),
            SourceTalkgroupAssignment("9900001", "NEDECN", 3181, Timeslot.TS2, AssignmentKind.STATIC),
            SourceTalkgroupAssignment("9900001", "NEDECN", 8802, Timeslot.TS2, AssignmentKind.DYNAMIC),
            SourceTalkgroupAssignment("9900001", "NEDECN", 9, Timeslot.TS2, AssignmentKind.STATIC),
            // The newer layout: tables by timeslot, PTT links dynamic.
            SourceTalkgroupAssignment("9900006", "NEDECN", 759, Timeslot.TS1, AssignmentKind.STATIC),
            SourceTalkgroupAssignment("9900006", "NEDECN", 9998, Timeslot.TS1, AssignmentKind.DYNAMIC),
            SourceTalkgroupAssignment("9900006", "NEDECN", 3181, Timeslot.TS2, AssignmentKind.STATIC),
        )
        batch.repeaters[3].txHz shouldBe 443_475_000L
        batch.talkgroups shouldContainAll listOf(SourceTalkgroup("NEDECN", 9998, "Parrot"), SourceTalkgroup("NEDECN", 3181, "New England Wide"))
        batch.toString() shouldNotContain "Pat Example"
        batch.toString() shouldNotContain "trustee@"
    }

    @Test
    fun `robots txt is read first, and the pause comes before every page after it`() {
        plugin.fetch(Context(mapOf(NedecnPlugin.PAUSE to 3L)))

        events shouldContainExactly listOf(
            "GET /robots.txt",
            "pause 3s", "GET /home/repeaters/",
            "pause 3s", "GET /home/repeaters/vermont-repeaters/sampleton-n0call/",
            "pause 3s", "GET /home/repeaters/vermont-repeaters/hilltop-n1call/",
            "pause 3s", "GET /home/repeaters/vermont-repeaters/ridgeline-n5call/",
            "pause 3s", "GET /home/repeaters/new-hampshire-repeaters/elsewhere-n2call/",
        )
    }

    @Test
    fun `a robots txt that disallows the pages stops the run before any page is fetched`() {
        pages["/robots.txt"] = "User-agent: *\nDisallow:\n\nUser-agent: dmr-codeplug-generator\nDisallow: /home/\n"

        val e = shouldThrow<IllegalArgumentException> { plugin.fetch(Context()) }

        e.message shouldContain "robots.txt does not allow"
        events shouldContainExactly listOf("GET /robots.txt")
    }

    @Test
    fun `a site without robots txt is read`() {
        pages.remove("/robots.txt")

        plugin.fetch(Context()).repeaters.map { it.callsign } shouldContainExactly listOf("N0CALL", "N1CALL", "N3CALL", "N5CALL", "N2CALL")
    }

    @Test
    fun `an index without the repeater table fails the run`() {
        pages["/home/repeaters/"] = resource("changed.html")

        val e = shouldThrow<IllegalArgumentException> { plugin.fetch(Context()) }

        e.message shouldContain "no repeater table"
        events.filter { it.startsWith("GET") } shouldContainExactly listOf("GET /robots.txt", "GET /home/repeaters/")
    }

    @Test
    fun `a page that cannot be fetched or read is a warning and its repeater keeps no plan`() {
        val ctx = Context()

        val batch = plugin.fetch(ctx)

        batch.assignments.map { it.repeaterNativeKey }.toSet() shouldBe setOf("9900001", "9900006")
        ctx.warnings.single { it.startsWith("/home/repeaters/new-hampshire-repeaters/elsewhere-n2call/") } shouldContain "kept without its plan"
        ctx.warnings.single { it.startsWith("N1CALL") } shouldContain "no page of its own"
        ctx.warnings.single { it.startsWith("N3CALL") } shouldContain "no page of its own"
    }

    @Test
    fun `regions keep only their repeaters and read only their pages`() {
        val batch = plugin.fetch(Context(mapOf(NedecnPlugin.REGIONS to "New Hampshire")))

        batch.repeaters.map { it.callsign } shouldContainExactly listOf("N2CALL")
        batch.assignments.shouldBeEmpty()
        events.filter { it.startsWith("GET") } shouldContainExactly listOf(
            "GET /robots.txt", "GET /home/repeaters/", "GET /home/repeaters/new-hampshire-repeaters/elsewhere-n2call/",
        )
    }

    @Test
    fun `new feeds of this plugin run weekly`() {
        plugin.defaultSchedule shouldBe "0 30 4 * * SUN"
    }
}
