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

plugins {
    // Kotlin, toolchain, test setup and the Spring compiler plugin (build-logic/).
    id("dmr.spring-conventions")
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.jte)
}

version = "0.1.0-SNAPSHOT"

dependencies {
    implementation(project(":plugin-api"))
    implementation(project(":plugins:source-csv-import"))
    implementation(project(":plugins:source-cpeditor-import"))
    implementation(project(":plugins:source-brandmeister-talkgroups"))
    implementation(project(":plugins:source-radioid-contacts"))
    implementation(project(":plugins:source-radioid-repeaters"))
    implementation(project(":plugins:source-nedecn"))
    implementation(project(":plugins:source-qdmr-import"))
    implementation(project(":plugins:source-chirp-import"))
    implementation(project(":plugins:source-anytone-import"))
    implementation(project(":plugins:target-qdmr"))
    implementation(project(":plugins:target-dm32uv-cps"))
    implementation(project(":plugins:target-anytone-cps"))
    implementation(project(":plugins:target-cpeditor"))
    implementation(project(":plugins:transform-core"))
    implementation(platform(libs.spring.boot.dependencies))
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.security.oauth2.client)
    implementation(libs.spring.boot.starter.data.jdbc)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.flyway.postgresql)
    implementation(libs.jackson.kotlin)
    implementation(libs.kotlin.reflect)
    implementation(libs.jte.spring.boot.starter)
    implementation(libs.jte.kotlin)
    implementation(libs.webjars.locator.lite)
    implementation(libs.htmx)
    implementation(libs.bootstrap)
    implementation(libs.bootstrap.icons)
    runtimeOnly(libs.postgresql)
    annotationProcessor(platform(libs.spring.boot.dependencies))
    annotationProcessor(libs.spring.boot.configuration.processor)

    testImplementation(platform(libs.spring.boot.dependencies))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.webmvc.test)
    testImplementation(libs.spring.boot.starter.security.test)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit)
}

// Precompile JTE templates into the jar; dev mode in application-dev.yml reloads them from source.
jte {
    generate()
    binaryStaticContent = true
}

// Only the executable Boot jar is needed, under a fixed name for docker/Dockerfile.
tasks.named<Jar>("jar") { enabled = false }
tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    archiveFileName = "dmr-codeplug-generator.jar"
}

// bootRun is for development: the dev profile (live templates, local-login) unless a
// profile is chosen explicitly.
tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    if (providers.environmentVariable("SPRING_PROFILES_ACTIVE").orNull == null) {
        systemProperty("spring.profiles.active", "dev")
    }
}
