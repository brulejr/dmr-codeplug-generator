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

package io.brulejr.plugin

import io.brulejr.pluginapi.Plugin
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Clock

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PluginDatafill::class)
class PluginConfiguration {

    /** Collects every `Plugin` bean the plugin modules' auto-configurations declare (ADR-0001), even none. */
    @Bean
    fun pluginSettingRepository(jdbcClient: JdbcClient): PluginSettingRepository = PluginSettingRepository(jdbcClient)

    @Bean
    fun pluginService(
        plugins: ObjectProvider<Plugin>,
        pluginDatafill: PluginDatafill,
        pluginSettingRepository: PluginSettingRepository,
        clock: Clock,
    ): PluginService = PluginService(plugins.orderedStream().toList(), pluginDatafill, pluginSettingRepository, clock)

    @Bean
    fun pluginHealthIndicator(pluginService: PluginService): PluginHealthIndicator =
        PluginHealthIndicator(pluginService)

    @Bean
    fun pluginInfoContributor(pluginService: PluginService): PluginInfoContributor =
        PluginInfoContributor(pluginService)
}
