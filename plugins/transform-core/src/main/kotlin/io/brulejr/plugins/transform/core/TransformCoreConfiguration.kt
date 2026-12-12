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

package io.brulejr.plugins.transform.core

import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean

/** Loaded through `AutoConfiguration.imports`; off with `dmr.plugins.transform-core.enabled=false`. */
@AutoConfiguration
@ConditionalOnProperty(prefix = "dmr.plugins.transform-core", name = ["enabled"], matchIfMissing = true)
@EnableConfigurationProperties(TransformCoreDatafill::class)
class TransformCoreConfiguration {
    @Bean
    fun zonesTransformPlugin(): ZonesTransformPlugin = ZonesTransformPlugin()

    @Bean
    fun namesTransformPlugin(): NamesTransformPlugin = NamesTransformPlugin()

    @Bean
    fun scanListsTransformPlugin(): ScanListsTransformPlugin = ScanListsTransformPlugin()

    @Bean
    fun orderTransformPlugin(): OrderTransformPlugin = OrderTransformPlugin()

    @Bean
    fun transformCoreHealthIndicator(): TransformCoreHealthIndicator = TransformCoreHealthIndicator()

    @Bean
    fun transformCoreInfoContributor(
        zonesTransformPlugin: ZonesTransformPlugin,
        namesTransformPlugin: NamesTransformPlugin,
        scanListsTransformPlugin: ScanListsTransformPlugin,
        orderTransformPlugin: OrderTransformPlugin,
    ): TransformCoreInfoContributor =
        TransformCoreInfoContributor(listOf(zonesTransformPlugin, namesTransformPlugin, scanListsTransformPlugin, orderTransformPlugin))
}
