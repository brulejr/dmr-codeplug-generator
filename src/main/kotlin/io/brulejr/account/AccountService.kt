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

import java.time.Clock
import java.time.Instant

/**
 * Accounts: maps Authelia groups to roles, creates or refreshes an account on each login,
 * and keeps the operator profile. Every method works on the caller's own account only.
 */
class AccountService(
    private val repository: AccountRepository,
    private val datafill: AccountDatafill,
    private val clock: Clock,
) {
    fun loginMode(): LoginMode = datafill.loginMode

    /**
     * Roles for a set of OIDC groups: none without the operator group, which is required to
     * log in at all; `ADMIN` as well with the admin group.
     */
    fun rolesFor(groups: Collection<String>): Set<String> = when {
        datafill.operatorGroup !in groups -> emptySet()
        datafill.adminGroup in groups -> setOf(OPERATOR, ADMIN)
        else -> setOf(OPERATOR)
    }

    /** Creates the account on first login, or refreshes its name, email and admin flag. */
    fun recordLogin(identity: LoginIdentity): Account {
        val now = Instant.now(clock)
        val existing = repository.findByOidcIssuerAndOidcSubject(identity.issuer, identity.subject)
        val account = existing?.copy(
            username = identity.username,
            email = identity.email,
            admin = identity.admin,
            lastLoginAt = now,
        ) ?: Account(
            oidcIssuer = identity.issuer,
            oidcSubject = identity.subject,
            username = identity.username,
            email = identity.email,
            callsign = null,
            dmrId = null,
            admin = identity.admin,
            createdAt = now,
            lastLoginAt = now,
        )
        return repository.save(account)
    }

    /** The caller's account, created if this session began without a recorded login (HTTP Basic). */
    fun currentAccount(identity: LoginIdentity): Account =
        repository.findByOidcIssuerAndOidcSubject(identity.issuer, identity.subject) ?: recordLogin(identity)

    /** Saves the profile; the callsign is stored upper case, blanks as not set. */
    fun updateProfile(account: Account, form: ProfileForm): Account =
        repository.save(
            account.copy(
                callsign = form.callsign?.trim()?.uppercase()?.ifEmpty { null },
                dmrId = form.dmrId,
            ),
        )

    fun count(): Long = repository.count()

    companion object {
        const val OPERATOR = "OPERATOR"
        const val ADMIN = "ADMIN"
        const val OPERATOR_AUTHORITY = "ROLE_$OPERATOR"
        const val ADMIN_AUTHORITY = "ROLE_$ADMIN"
    }
}
