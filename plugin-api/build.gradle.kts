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

// The contract between the application and its plugins (PLAN.md §5.5). Kotlin standard
// library only: no Spring, so plugins and the IR stay framework-free.

plugins {
    id("dmr.kotlin-conventions")
}

val allowedGroups = setOf("org.jetbrains.kotlin", "org.jetbrains")

val verifyStdlibOnly = tasks.register("verifyStdlibOnly") {
    description = "Fails if plugin-api depends on anything beyond the Kotlin standard library."
    group = "verification"
    val groups = configurations.runtimeClasspath.map { classpath ->
        classpath.incoming.resolutionResult.allComponents
            .map { it.id }
            .filterIsInstance<ModuleComponentIdentifier>()
            .map { it.group }
    }
    doLast {
        val extra = groups.get().filterNot { it in allowedGroups }.toSortedSet()
        check(extra.isEmpty()) { "plugin-api must use the Kotlin standard library only; found $extra" }
    }
}

tasks.named("check") { dependsOn(verifyStdlibOnly) }
