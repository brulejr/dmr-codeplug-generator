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

package io.brulejr.recipe

import io.brulejr.catalog.CatalogService
import io.brulejr.contacts.ContactsService
import io.brulejr.ingest.IngestService
import io.brulejr.plugin.PluginService
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RecipeDatafill::class)
class RecipeConfiguration {

    @Bean
    fun recipeRepository(jdbcClient: JdbcClient, jsonMapper: JsonMapper): RecipeRepository = RecipeRepository(jdbcClient, jsonMapper)

    @Bean
    fun codeplugEditRepository(jdbcClient: JdbcClient, jsonMapper: JsonMapper): CodeplugEditRepository =
        CodeplugEditRepository(jdbcClient, jsonMapper)

    @Bean
    fun recipeFileStore(recipeDatafill: RecipeDatafill): RecipeFileStore =
        RecipeFileStore(recipeDatafill.fileDir, recipeDatafill.maxFileSize.toBytes())

    @Bean
    fun recipeService(
        recipeRepository: RecipeRepository,
        codeplugEditRepository: CodeplugEditRepository,
        recipeFileStore: RecipeFileStore,
        pluginService: PluginService,
        ingestService: IngestService,
        catalogService: CatalogService,
        contactsService: ContactsService,
        recipeDatafill: RecipeDatafill,
        transactionTemplate: TransactionTemplate,
        clock: Clock,
    ): RecipeService =
        RecipeService(recipeRepository, codeplugEditRepository, recipeFileStore, pluginService, ingestService, catalogService, contactsService, recipeDatafill, transactionTemplate, clock)

    @Bean
    fun recipeHealthIndicator(recipeService: RecipeService): RecipeHealthIndicator = RecipeHealthIndicator(recipeService)

    @Bean
    fun recipeInfoContributor(recipeService: RecipeService): RecipeInfoContributor = RecipeInfoContributor(recipeService)
}
