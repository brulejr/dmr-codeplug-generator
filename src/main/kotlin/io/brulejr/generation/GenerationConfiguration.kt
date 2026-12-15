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

package io.brulejr.generation

import io.brulejr.catalog.CatalogService
import io.brulejr.contacts.ContactsService
import io.brulejr.plugin.PluginService
import io.brulejr.recipe.RecipeService
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.EnableScheduling
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GenerationDatafill::class)
@EnableScheduling
class GenerationConfiguration {

    @Bean
    fun generationRepository(jdbcClient: JdbcClient, jsonMapper: JsonMapper): GenerationRepository = GenerationRepository(jdbcClient, jsonMapper)

    @Bean
    fun artifactPackager(jsonMapper: JsonMapper): ArtifactPackager = ArtifactPackager(jsonMapper)

    @Bean
    fun generationProgress(): GenerationProgress = GenerationProgress()

    /** Virtual threads; the service's own limit bounds how many generations run at once. */
    @Bean(destroyMethod = "close")
    fun generationExecutor(): ExecutorService = Executors.newVirtualThreadPerTaskExecutor()

    @Bean
    fun codeplugBuilder(recipeService: RecipeService, pluginService: PluginService): CodeplugBuilder =
        CodeplugBuilder(recipeService, pluginService)

    @Bean
    fun codeplugEditService(recipeService: RecipeService, codeplugBuilder: CodeplugBuilder, catalogService: CatalogService): CodeplugEditService =
        CodeplugEditService(recipeService, codeplugBuilder, catalogService)

    @Bean
    fun generationService(
        generationRepository: GenerationRepository,
        recipeService: RecipeService,
        codeplugBuilder: CodeplugBuilder,
        contactsService: ContactsService,
        artifactPackager: ArtifactPackager,
        generationProgress: GenerationProgress,
        generationExecutor: ExecutorService,
        generationDatafill: GenerationDatafill,
        clock: Clock,
    ): GenerationService = GenerationService(
        generationRepository, recipeService, codeplugBuilder, contactsService, artifactPackager, generationProgress,
        generationExecutor, generationDatafill, clock,
    )

    /** Runs still queued or running at startup were cut short by a restart. */
    @Bean
    fun generationInterruptedRuns(generationService: GenerationService): ApplicationRunner =
        ApplicationRunner { generationService.failInterruptedRuns() }

    @Bean
    fun generationPurge(generationService: GenerationService): GenerationPurge = GenerationPurge(generationService)

    @Bean
    fun generationHealthIndicator(generationService: GenerationService): GenerationHealthIndicator =
        GenerationHealthIndicator(generationService)

    @Bean
    fun generationInfoContributor(generationService: GenerationService): GenerationInfoContributor =
        GenerationInfoContributor(generationService)
}
