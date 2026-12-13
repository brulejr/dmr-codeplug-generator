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

package io.brulejr.plugins.target.dm32uvcps

import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean

/** Wires the DM-32UV CPS target, its health indicator and its info contribution. */
@AutoConfiguration
@ConditionalOnProperty(prefix = "dmr.plugins.target-dm32uv-cps", name = ["enabled"], matchIfMissing = true)
@EnableConfigurationProperties(Dm32uvCpsTargetDatafill::class)
class Dm32uvCpsTargetConfiguration {

    @Bean
    fun dm32uvCpsTargetPlugin(): Dm32uvCpsTargetPlugin = Dm32uvCpsTargetPlugin()

    @Bean
    fun dm32uvCpsTargetHealthIndicator(dm32uvCpsTargetDatafill: Dm32uvCpsTargetDatafill): Dm32uvCpsTargetHealthIndicator =
        Dm32uvCpsTargetHealthIndicator(dm32uvCpsTargetDatafill)

    @Bean
    fun dm32uvCpsTargetInfoContributor(dm32uvCpsTargetPlugin: Dm32uvCpsTargetPlugin): Dm32uvCpsTargetInfoContributor =
        Dm32uvCpsTargetInfoContributor(dm32uvCpsTargetPlugin)
}
