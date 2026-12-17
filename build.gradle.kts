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

// The version is in gradle.properties: plain for a release, -SNAPSHOT between releases (ADR-0042).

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

// Build info in the jar, so /actuator/info reports the version and commit that is running
// (ADR-0042). No time: it would make every build differ.
val gitCommit = providers.exec {
    commandLine("git", "rev-parse", "--short=12", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().ifEmpty { "unknown" } }
springBoot {
    buildInfo {
        excludes = setOf("time")
        properties {
            additional = mapOf("commit" to gitCommit.get())
        }
    }
}

// The release script's own checks (scripts/release.sh, ADR-0042), with the other checks.
val testReleaseScript by tasks.registering(Exec::class) {
    description = "Runs scripts/test-release.sh against throwaway git repositories."
    group = "verification"
    commandLine("bash", "scripts/test-release.sh")
    inputs.files("scripts/release.sh", "scripts/test-release.sh")
    outputs.file(layout.buildDirectory.file("test-release.ok"))
    doLast { layout.buildDirectory.file("test-release.ok").get().asFile.writeText("ok\n") }
}
tasks.named("check") { dependsOn(testReleaseScript) }

// bootRun is for development: the dev profile (live templates, local-login) unless a
// profile is chosen explicitly.
tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    if (providers.environmentVariable("SPRING_PROFILES_ACTIVE").orNull == null) {
        systemProperty("spring.profiles.active", "dev")
    }
}

// The tests keep recipe files under build/test-recipe-files. Each run starts with an empty
// database, so recipe ids repeat across runs: an earlier run's files must not pass for this one's.
tasks.named<Test>("test") {
    val recipeFiles = layout.buildDirectory.dir("test-recipe-files")
    doFirst { recipeFiles.get().asFile.deleteRecursively() }
}
