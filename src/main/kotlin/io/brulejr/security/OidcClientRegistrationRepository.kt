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

package io.brulejr.security

import io.brulejr.account.AccountDatafill
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.ClientRegistrations

/**
 * The single Authelia client registration. Issuer, client id and secret are checked at
 * startup; the issuer's discovery document is fetched on the first login, so the
 * application starts, and reports healthy, while Authelia is down. A failed fetch is
 * retried on the next login.
 */
class OidcClientRegistrationRepository(oidc: AccountDatafill.Oidc) : ClientRegistrationRepository {

    private val issuerUri = required(oidc.issuerUri, "issuer-uri")
    private val clientId = required(oidc.clientId, "client-id")
    private val clientSecret = required(oidc.clientSecret, "client-secret")

    private val registration: ClientRegistration by lazy {
        ClientRegistrations.fromIssuerLocation(issuerUri)
            .registrationId(REGISTRATION_ID)
            .clientName("Authelia")
            .clientId(clientId)
            .clientSecret(clientSecret)
            .scope("openid", "profile", "email", "groups")
            .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
            .build()
    }

    override fun findByRegistrationId(registrationId: String): ClientRegistration? =
        if (registrationId == REGISTRATION_ID) registration else null

    companion object {
        const val REGISTRATION_ID = "authelia"
        const val LOGIN_URL = "/oauth2/authorization/$REGISTRATION_ID"

        private fun required(value: String?, name: String): String {
            require(!value.isNullOrBlank()) {
                "dmr.account.oidc.$name (DMR_ACCOUNT_OIDC_${name.uppercase().replace('-', '_')}) is required for OIDC login"
            }
            return value
        }
    }
}
