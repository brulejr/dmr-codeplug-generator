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

import io.brulejr.pluginapi.radio.DmrLimits
import io.brulejr.pluginapi.radio.Timeslot
import io.brulejr.pluginapi.source.AssignmentKind
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.net.URI

/**
 * Reads NEDECN's pages (ADR-0040). Columns are found by their header names and page values by
 * their labels, so small layout changes do not shift them.
 */
object NedecnParser {
    private val MHZ = BigDecimal(1_000_000)
    private val FREQUENCY = Regex("""^(\d{2,3}(?:\.\d+)?)\s*([+-])?$""")
    private val PAGE_LINK = Regex("""/home/repeaters/([a-z0-9-]+)-repeaters/[^/?#]+/?$""")
    private val PLAN_LINE = Regex(
        """^Time\s*Slot\s*#?\s*([12])\s*[-–—:]+\s*Group\s*Call\s*(\d+)\s*=\s*(.*?)\s*(\*)?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The index's repeater rows and its links to repeater pages, resolved against [base].
     *
     * @throws IllegalArgumentException when the page has no table with call sign, frequency and color code columns
     */
    fun index(html: String, base: URI): NedecnIndex {
        val doc = Jsoup.parse(html, base.toString())
        val tables = doc.select("table").mapNotNull { table ->
            val rows = table.select("tr")
            val header = rows.firstOrNull()?.select("th, td")?.map { key(it.text()) } ?: return@mapNotNull null
            val columns = COLUMNS.mapValues { (_, names) -> header.indexOfFirst { it in names } }
            if (columns.getValue(CALLSIGN) < 0 || columns.getValue(FREQ) < 0 || columns.getValue(COLOR) < 0) return@mapNotNull null
            columns to rows.drop(1)
        }
        require(tables.isNotEmpty()) { "NEDECN's repeaters page has no repeater table; has the site changed?" }
        val rows = tables.flatMap { (columns, rows) -> rows.mapNotNull { row(it, columns) } }
        val host = base.host
        val pages = doc.select("a[href]").mapNotNull { link ->
            val href = runCatching { URI(link.absUrl("href")) }.getOrNull() ?: return@mapNotNull null
            if (href.host != host) return@mapNotNull null
            val match = PAGE_LINK.find(href.path ?: "") ?: return@mapNotNull null
            URI(href.scheme, href.authority, href.path, null, null) to match.groupValues[1].replace('-', ' ')
        }.distinctBy { it.first }
        return NedecnIndex(rows, pages)
    }

    /**
     * One repeater's page, in either of the site's layouts: labelled lines (`Callsign: …`,
     * `Time Slot #1 – Group Call 3172 = Northeast`), or a two-column settings table with a
     * talkgroup table under a `Timeslot 1 Talkgroups` heading for each timeslot. The trustee
     * lines are ignored.
     */
    fun page(html: String): NedecnPage {
        val doc = Jsoup.parse(html)
        val root = doc.selectFirst("article") ?: doc.body()
        val lines = lines(root)
        fun value(vararg labels: String): String? = lines.firstNotNullOfOrNull { line ->
            labels.firstNotNullOfOrNull { label ->
                Regex("""^${Regex.escape(label)}\s*:\s*(.+)$""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)?.trim()
            }
        }
        val lined = lines.mapNotNull { line ->
            val match = PLAN_LINE.find(line) ?: return@mapNotNull null
            val (slot, number, name, star) = match.destructured
            val talkgroup = number.toIntOrNull()?.takeIf { it in DmrLimits.DMR_IDS } ?: return@mapNotNull null
            NedecnPage.Entry(
                timeslot = if (slot == "1") Timeslot.TS1 else Timeslot.TS2,
                number = talkgroup,
                name = name.removeSuffix("*").trim().take(MAX_NAME).ifEmpty { null },
                kind = if (star.isNotEmpty() || name.endsWith("*")) AssignmentKind.DYNAMIC else AssignmentKind.STATIC,
            )
        }
        val plan = (lined + tablePlan(root)).distinctBy { it.timeslot to it.number }
        return NedecnPage(
            callsign = value("Callsign", "Call Sign")?.substringBefore(' ')?.uppercase(),
            rxHz = value("Frequency")?.let { hz(it.substringBefore(' ')) },
            offsetHz = value("Offset")?.let { offset(it.substringBefore(' ')) },
            colorCode = value("ColorCode", "Color Code")?.substringBefore(' ')?.toIntOrNull()?.takeIf { it in DmrLimits.COLOR_CODES },
            plan = plan,
        )
    }

    /** `446.47500` (MHz) in Hz. */
    fun hz(mhz: String): Long? = mhz.trim().toBigDecimalOrNull()?.multiply(MHZ)?.toLong()?.takeIf { it > 0 }

    /** `-5.000` or `+0.600` (MHz) in Hz, signed; null when it is not an offset. */
    fun offset(mhz: String): Long? = mhz.trim().toBigDecimalOrNull()?.multiply(MHZ)?.toLong()?.takeIf { it in -MAX_OFFSET_HZ..MAX_OFFSET_HZ }

    private fun row(row: Element, columns: Map<String, Int>): NedecnRow? {
        val cells = row.select("td, th").map { it.text().trim() }
        fun cell(column: String) = columns.getValue(column).takeIf { it >= 0 }?.let { cells.getOrNull(it) }?.ifEmpty { null }
        val callsign = cell(CALLSIGN)?.uppercase() ?: return null
        val frequency = FREQUENCY.find(cell(FREQ).orEmpty()) ?: return null
        val rxHz = hz(frequency.groupValues[1]) ?: return null
        return NedecnRow(
            callsign = callsign,
            city = cell(LOCATION)?.take(MAX_NAME),
            state = cell(STATE),
            rxHz = rxHz,
            shift = frequency.groupValues[2].firstOrNull(),
            colorCode = cell(COLOR)?.toIntOrNull()?.takeIf { it in DmrLimits.COLOR_CODES },
            dmrId = cell(DMR_ID)?.takeIf { id -> id.all(Char::isDigit) },
            network = cell(NETWORK)?.take(MAX_NETWORK),
        )
    }

    /**
     * The plan from the newer layout's talkgroup tables: a header with Talkgroup ID, Link Status
     * and Description, under a heading naming the timeslot. `PTT` links are `DYNAMIC`.
     */
    private fun tablePlan(root: Element): List<NedecnPage.Entry> = root.select("table").flatMap { table ->
        val rows = table.select("tr")
        val header = rows.firstOrNull()?.select("th, td")?.map { key(it.text()) } ?: return@flatMap emptyList()
        val number = header.indexOfFirst { it in setOf("talkgroupid", "talkgroup", "tg", "tgid") }
        if (number < 0) return@flatMap emptyList()
        val status = header.indexOfFirst { it in setOf("linkstatus", "status", "link") }
        val description = header.indexOfFirst { it in setOf("description", "name") }
        val timeslot = heading(table)?.let { TIMESLOT_HEADING.find(it)?.groupValues?.get(1) } ?: return@flatMap emptyList()
        rows.drop(1).mapNotNull { row ->
            val cells = row.select("td, th").map { it.text().trim() }
            val talkgroup = cells.getOrNull(number)?.toIntOrNull()?.takeIf { it in DmrLimits.DMR_IDS } ?: return@mapNotNull null
            val link = cells.getOrNull(status).orEmpty()
            NedecnPage.Entry(
                timeslot = if (timeslot == "1") Timeslot.TS1 else Timeslot.TS2,
                number = talkgroup,
                name = cells.getOrNull(description)?.removeSuffix("*")?.trim()?.take(MAX_NAME)?.ifEmpty { null },
                kind = if (link.contains("ptt", ignoreCase = true)) AssignmentKind.DYNAMIC else AssignmentKind.STATIC,
            )
        }
    }

    /** The nearest heading before [table] or the block that holds it. */
    private fun heading(table: Element): String? {
        var block: Element? = table
        while (block != null) {
            var sibling = block.previousElementSibling()
            while (sibling != null) {
                if (sibling.tagName() in HEADINGS) return sibling.text()
                if (sibling.selectFirst("table") != null || sibling.tagName() == "table") return null
                sibling = sibling.previousElementSibling()
            }
            block = block.parent()?.takeIf { it.tagName() != "article" && it.tagName() != "body" }
        }
        return null
    }

    /** The element's text, one line per paragraph, line break or block; two-cell table rows read `label: value`. */
    private fun lines(root: Element): List<String> {
        val copy = root.clone()
        copy.select("script, style").remove()
        copy.select("tr").forEach { row ->
            val cells = row.select("td, th")
            if (cells.size == 2) row.text(cells[0].text().trim().removeSuffix(":") + ": " + cells[1].text().trim())
        }
        copy.select("br").forEach { it.after("\n") }
        copy.select("p, div, li, tr, h1, h2, h3, h4, h5, h6").forEach { it.after("\n") }
        return copy.wholeText().lines().map { it.replace(' ', ' ').trim() }.filter(String::isNotEmpty)
    }

    private fun key(text: String) = text.lowercase().replace(Regex("[^a-z]"), "")

    private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val TIMESLOT_HEADING = Regex("""Time\s*slot\s*#?\s*([12])""", RegexOption.IGNORE_CASE)

    private const val CALLSIGN = "callsign"
    private const val LOCATION = "location"
    private const val STATE = "state"
    private const val FREQ = "frequency"
    private const val COLOR = "color"
    private const val DMR_ID = "dmrid"
    private const val NETWORK = "network"
    private val COLUMNS = mapOf(
        CALLSIGN to setOf("callsign"),
        LOCATION to setOf("location", "city"),
        STATE to setOf("state"),
        FREQ to setOf("frequency", "output"),
        COLOR to setOf("colorcode", "cc"),
        DMR_ID to setOf("digitalid", "dmrid", "repeaterid"),
        NETWORK to setOf("network"),
    )
    private const val MAX_NAME = 200
    private const val MAX_NETWORK = 40
    private const val MAX_OFFSET_HZ = 50_000_000L
}
