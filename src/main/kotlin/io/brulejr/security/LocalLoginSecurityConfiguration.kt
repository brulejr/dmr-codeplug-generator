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
import io.brulejr.account.AccountService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.core.userdetails.User
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.crypto.factory.PasswordEncoderFactories
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.provisioning.InMemoryUserDetailsManager
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.util.matcher.RequestMatcher

/**
 * Development and docker/local login (profile `local-login`): form login with the users in
 * `dmr.account.local.users`, and HTTP Basic on the API paths for Bruno. Never in production
 * ([LoginModeGuard]).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "dmr.account", name = ["login-mode"], havingValue = "local")
class LocalLoginSecurityConfiguration {

    @Bean
    fun localPasswordEncoder(): PasswordEncoder = PasswordEncoderFactories.createDelegatingPasswordEncoder()

    @Bean
    fun localUserDetailsService(accountDatafill: AccountDatafill, localPasswordEncoder: PasswordEncoder): UserDetailsService {
        val users = accountDatafill.local.users
        require(users.isNotEmpty()) { "dmr.account.local.users must list at least one user for local login" }
        return InMemoryUserDetailsManager(
            users.map { user ->
                val roles = if (user.admin) arrayOf(AccountService.OPERATOR, AccountService.ADMIN) else arrayOf(AccountService.OPERATOR)
                User.withUsername(user.username)
                    .password(localPasswordEncoder.encode(user.password))
                    .roles(*roles)
                    .build()
            },
        )
    }

    @Bean
    fun localSecurityFilterChain(http: HttpSecurity, accountService: AccountService): SecurityFilterChain {
        http {
            authorizeHttpRequests { applicationRules() }
            formLogin {
                // The console's own page (LoginViewController); it also serves ?error and ?logout.
                loginPage = "/login"
                permitAll()
                authenticationSuccessHandler = LocalLoginSuccessHandler(accountService)
            }
            httpBasic { }
            // API tools such as Bruno send HTTP Basic credentials with each request and have no
            // CSRF token. Browsers never send this header on their own here (the API answers 401
            // without a Basic challenge), so skipping CSRF for it opens nothing to other sites.
            csrf { ignoringRequestMatchers(API_WITH_CREDENTIALS) }
            exceptionHandling { consoleExceptionRules("/login") }
            requestCache { requestCache = consoleRequestCache() }
            // Spring's default success URL, /login?logout, which the login page shows as
            // "signed out"; permitted, so it is never saved and replayed after the next login.
            logout { permitAll() }
        }
        return http.build()
    }
}

private val API_WITH_CREDENTIALS = RequestMatcher {
    it.requestURI.removePrefix(it.contextPath).startsWith("/api/") && it.getHeader("Authorization") != null
}
