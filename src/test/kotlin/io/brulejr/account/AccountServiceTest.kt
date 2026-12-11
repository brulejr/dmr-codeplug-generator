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

package io.brulejr.account

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class AccountServiceTest {

    private val now = Instant.parse("2026-12-11T12:00:00Z")
    private val repository = mockk<AccountRepository>()
    private val service = AccountService(
        repository,
        AccountDatafill(operatorGroup = "ops", adminGroup = "admins"),
        Clock.fixed(now, ZoneOffset.UTC),
    )

    @Test
    fun `operator group is required for any role`() {
        service.rolesFor(listOf("admins", "users")).shouldBeEmpty()
        service.rolesFor(emptyList()).shouldBeEmpty()
    }

    @Test
    fun `operator group gives the operator role, admin group adds admin`() {
        service.rolesFor(listOf("ops")) shouldContainExactlyInAnyOrder listOf("OPERATOR")
        service.rolesFor(listOf("ops", "admins")) shouldContainExactlyInAnyOrder listOf("OPERATOR", "ADMIN")
    }

    @Test
    fun `profile callsign is trimmed and upper-cased, blank means not set`() {
        val saved = slot<Account>()
        every { repository.save(capture(saved)) } answers { saved.captured }
        val account = Account(1, "iss", "sub", "jdoe", null, "OLD1", 1, false, now, now)

        service.updateProfile(account, ProfileForm(" n0call ", 3123456)).callsign shouldBe "N0CALL"
        service.updateProfile(account, ProfileForm("  ", null)).callsign shouldBe null
        saved.captured.dmrId shouldBe null
    }
}
