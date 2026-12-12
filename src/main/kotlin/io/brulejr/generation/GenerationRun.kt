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

import java.time.Instant

/**
 * One generation of a recipe for one of its targets (ADR-0028): its outcome, report counts
 * and, once it succeeded, its ZIP.
 */
data class GenerationRun(
    val id: Long,
    val recipeId: Long?,
    val ownerId: Long,
    val recipeName: String,
    val targetPluginId: String,
    val deviceProfileId: String,
    val status: GenerationStatus,
    val startedAt: Instant,
    val finishedAt: Instant?,
    val artifactPath: String?,
    val counts: Map<String, Int>,
    val error: String?,
) {
    /** The ZIP's file name, as the download offers it. */
    val artifactName: String? get() = artifactPath?.substringAfterLast('/')

    /** The target and device profile as one value, as a recipe's targets hold it. */
    val target: String get() = "$targetPluginId/$deviceProfileId"
}
