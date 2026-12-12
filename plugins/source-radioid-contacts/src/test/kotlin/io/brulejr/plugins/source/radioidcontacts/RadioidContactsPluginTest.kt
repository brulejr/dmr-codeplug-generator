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

package io.brulejr.plugins.source.radioidcontacts

import io.brulejr.pluginapi.source.ContactFilter
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

/** Step 2a: RadioID's `user.csv`, made up here, read and filtered (ADR-0025). */
class RadioidContactsPluginTest {

    private val plugin = RadioidContactsPlugin(RadioidContactsDatafill())

    private val csv = """
        RADIO_ID,CALLSIGN,FIRST_NAME,LAST_NAME,CITY,STATE,COUNTRY
        1234501,N0CALL,Alex,Sample,Sampleton,Vermont,United States
        1234502,n1call,Bo,,Testville,New Hampshire,United States
        1234503,N2CALL,,,Lakeside,Ontario,Canada
        not-an-id,N3CALL,Cy,,Nowhere,Vermont,United States
        1234504,,Di,,Nowhere,Vermont,United States
        1234505,N4CALL,"Eve, Jr",Quote,Hilltop, Vermont ,United States
        1234506,N5CALL,Short
    """.trimIndent() + "\n"

    private fun read(filter: ContactFilter = ContactFilter(), skipped: MutableList<String> = mutableListOf()) =
        plugin.read(csv.byteInputStream(), filter) { skipped += it }.toList()

    @Test
    fun `every valid row becomes a contact, the rest are skipped with a reason`() {
        val skipped = mutableListOf<String>()

        val contacts = read(skipped = skipped)

        contacts.map { it.dmrId } shouldContainExactly listOf(1234501, 1234502, 1234503, 1234505)
        val first = contacts.first()
        first.callsign shouldBe "N0CALL"
        first.name shouldBe "Alex Sample"
        first.city shouldBe "Sampleton"
        first.region shouldBe "Vermont"
        first.country shouldBe "United States"
        contacts[1].callsign shouldBe "N1CALL"
        contacts[2].name shouldBe null
        contacts[3].name shouldBe "Eve, Jr Quote"
        skipped shouldHaveSize 3
        skipped[0] shouldContain "line 5"
        skipped[1] shouldContain "no callsign"
        skipped[2] shouldContain "columns"
    }

    @Test
    fun `countries and regions match trimmed and ignoring case, then the limit applies`() {
        read(ContactFilter(countries = setOf("united states"))).map { it.dmrId } shouldContainExactly listOf(1234501, 1234502, 1234505)
        read(ContactFilter(regions = setOf(" VERMONT"))).map { it.dmrId } shouldContainExactly listOf(1234501, 1234505)
        read(ContactFilter(countries = setOf("Canada"), regions = setOf("Vermont"))).shouldHaveSize(0)
        read(ContactFilter(countries = setOf("United States"), limit = 2)).map { it.dmrId } shouldContainExactly listOf(1234501, 1234502)
    }

    @Test
    fun `filters accept codes and names for RadioID's spelled-out places (ADR-0027)`() {
        read(ContactFilter(countries = setOf("US"), regions = setOf("VT"))).map { it.dmrId } shouldContainExactly listOf(1234501, 1234505)
        read(ContactFilter(countries = setOf("USA"), regions = setOf("US-NH"))).map { it.dmrId } shouldContainExactly listOf(1234502)
        read(ContactFilter(countries = setOf("CA"), regions = setOf("ON"))).map { it.dmrId } shouldContainExactly listOf(1234503)
        read(ContactFilter(regions = setOf("VT"))).first().region shouldBe "Vermont"
    }

    @Test
    fun `a file that is not RadioID's user list is refused`() {
        val e = shouldThrow<IllegalArgumentException> { plugin.read("id,call\n1,N0CALL\n".byteInputStream(), ContactFilter()).toList() }
        e.message!! shouldContain "RADIO_ID"
    }

    @Test
    fun `the download is RadioID's CSV, cached under its own name`() {
        plugin.download.url shouldBe "https://radioid.net/static/user.csv"
        plugin.download.fileName shouldBe "radioid-user.csv"
    }
}
