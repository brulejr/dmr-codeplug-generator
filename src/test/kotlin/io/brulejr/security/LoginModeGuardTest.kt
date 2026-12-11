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

import io.brulejr.DmrCodeplugGeneratorApplication
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.WebApplicationType
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.mock.env.MockEnvironment

class LoginModeGuardTest {

    @ParameterizedTest
    @ValueSource(strings = ["local-login", "dev"])
    fun `the application refuses to start with local login and prod`(localProfile: String) {
        val error = shouldThrow<IllegalStateException> {
            SpringApplicationBuilder(DmrCodeplugGeneratorApplication::class.java)
                .web(WebApplicationType.NONE)
                .profiles(localProfile, "prod")
                .run()
                .close()
        }
        error.message shouldContain "must not run with the prod profile"
    }

    @Test
    fun `the login-mode property alone also counts as local login`() {
        val environment = MockEnvironment().withProperty("dmr.account.login-mode", "local")
        environment.setActiveProfiles("prod")
        shouldThrow<IllegalStateException> { LoginModeGuard.check(environment) }
    }

    @Test
    fun `either one alone is fine`() {
        LoginModeGuard.check(MockEnvironment().apply { setActiveProfiles("prod") })
        LoginModeGuard.check(MockEnvironment().apply { setActiveProfiles("local-login") })
    }
}
