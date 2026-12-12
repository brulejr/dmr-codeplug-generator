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

package io.brulejr.contacts

import io.brulejr.plugin.PluginService
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.net.http.HttpClient
import java.time.Clock

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ContactsDatafill::class)
class ContactsConfiguration {

    @Bean(destroyMethod = "close")
    fun contactsHttpClient(contactsDatafill: ContactsDatafill): HttpClient = HttpClient.newBuilder()
        .connectTimeout(contactsDatafill.connectTimeout)
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    @Bean
    fun contactsService(
        pluginService: PluginService,
        contactsHttpClient: HttpClient,
        contactsDatafill: ContactsDatafill,
        clock: Clock,
    ): ContactsService = ContactsService(
        pluginService, contactsHttpClient, contactsDatafill, clock, userAgent(contactsDatafill.contactUrl),
    )

    @Bean
    fun contactsHealthIndicator(contactsService: ContactsService): ContactsHealthIndicator = ContactsHealthIndicator(contactsService)

    @Bean
    fun contactsInfoContributor(contactsService: ContactsService): ContactsInfoContributor = ContactsInfoContributor(contactsService)

    companion object {
        /** `dmr-codeplug-generator/<version> (+<contact URL>)`, as PLAN.md §7 asks of every download. */
        fun userAgent(contactUrl: String): String {
            val version = ContactsConfiguration::class.java.`package`?.implementationVersion ?: "dev"
            return "dmr-codeplug-generator/$version (+$contactUrl)"
        }
    }
}
