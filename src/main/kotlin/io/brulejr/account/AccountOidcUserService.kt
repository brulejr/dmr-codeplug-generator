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

import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import org.springframework.security.oauth2.core.oidc.user.OidcUser

/**
 * Completes an OIDC login: maps the `groups` claim to roles, refuses users outside the
 * operator group, and records the login on the user's account.
 */
class AccountOidcUserService(
    private val delegate: OAuth2UserService<OidcUserRequest, OidcUser>,
    private val accountService: AccountService,
) : OAuth2UserService<OidcUserRequest, OidcUser> {

    override fun loadUser(userRequest: OidcUserRequest): OidcUser {
        val user = delegate.loadUser(userRequest)
            ?: throw OAuth2AuthenticationException(OAuth2Error("invalid_user_info", "no user from the provider", null))
        val roles = accountService.rolesFor(user.getClaimAsStringList(GROUPS_CLAIM).orEmpty())
        if (roles.isEmpty()) {
            throw OAuth2AuthenticationException(
                OAuth2Error(NOT_OPERATOR, "not a member of the operator group", null),
            )
        }
        val authorities = user.authorities + roles.map { SimpleGrantedAuthority("ROLE_$it") }
        val accountUser = DefaultOidcUser(authorities, user.idToken, user.userInfo, IdTokenClaimNames.SUB)
        accountService.recordLogin(LoginIdentity.of(accountUser))
        return accountUser
    }

    companion object {
        const val GROUPS_CLAIM = "groups"

        /** OAuth2 error code for a login refused because the user is not an operator. */
        const val NOT_OPERATOR = "not_operator"
    }
}
