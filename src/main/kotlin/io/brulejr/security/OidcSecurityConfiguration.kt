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
import io.brulejr.account.AccountOidcUserService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.web.SecurityFilterChain

/** Production login: the app is an OIDC client of Authelia (ADR-0005). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "dmr.account", name = ["login-mode"], havingValue = "oidc", matchIfMissing = true)
class OidcSecurityConfiguration {

    @Bean
    fun clientRegistrationRepository(accountDatafill: AccountDatafill): ClientRegistrationRepository =
        OidcClientRegistrationRepository(accountDatafill.oidc)

    @Bean
    fun oidcSecurityFilterChain(
        http: HttpSecurity,
        clientRegistrationRepository: ClientRegistrationRepository,
        accountOidcUserService: AccountOidcUserService,
    ): SecurityFilterChain {
        http {
            authorizeHttpRequests { applicationRules() }
            oauth2Login {
                loginPage = OidcClientRegistrationRepository.LOGIN_URL
                userInfoEndpoint { oidcUserService = accountOidcUserService }
                authenticationFailureHandler = OidcLoginFailureHandler()
            }
            exceptionHandling { consoleExceptionRules(OidcClientRegistrationRepository.LOGIN_URL) }
            requestCache { requestCache = consoleRequestCache() }
            logout {
                // Ends the Authelia session too, where Authelia offers an end-session endpoint.
                logoutSuccessHandler = OidcClientInitiatedLogoutSuccessHandler(clientRegistrationRepository)
                    .apply { setPostLogoutRedirectUri("{baseUrl}/") }
            }
        }
        return http.build()
    }
}
