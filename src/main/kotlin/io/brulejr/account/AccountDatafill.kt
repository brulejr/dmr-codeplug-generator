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

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated

/**
 * Externalized configuration for accounts and login, bound from `dmr.account.*`.
 *
 * @property loginMode OIDC in production; LOCAL under the `local-login` profile
 * @property operatorGroup Authelia group required to log in at all
 * @property adminGroup Authelia group that adds `ROLE_ADMIN`
 * @property oidc the Authelia client; required in OIDC mode (checked when the login is set up)
 * @property local the form-login users; required in LOCAL mode
 */
@Validated
@ConfigurationProperties(prefix = "dmr.account")
data class AccountDatafill(
    val loginMode: LoginMode = LoginMode.OIDC,
    @field:NotBlank val operatorGroup: String,
    @field:NotBlank val adminGroup: String,
    @field:Valid val oidc: Oidc = Oidc(),
    @field:Valid val local: Local = Local(),
) {
    data class Oidc(
        val issuerUri: String? = null,
        val clientId: String? = null,
        val clientSecret: String? = null,
    )

    data class Local(
        @field:Valid val users: List<LocalUser> = emptyList(),
    )

    data class LocalUser(
        @field:Pattern(regexp = "^[a-z][a-z0-9_-]{1,31}$") val username: String,
        @field:Size(min = 12, message = "must be at least 12 characters") val password: String,
        val admin: Boolean = false,
    )
}
