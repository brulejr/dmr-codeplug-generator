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

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize
import org.springframework.validation.annotation.Validated
import java.nio.file.Path

/** @property maxRecipes how many recipes one user may have */
@Validated
@ConfigurationProperties(prefix = "dmr.recipe")
data class RecipeDatafill(
    @field:Min(1) @field:Max(10_000)
    val maxRecipes: Int = 100,
    /** The transforms a new recipe starts with, at their defaults (ADR-0029); those not loaded are skipped. */
    @field:Size(max = 20)
    val defaultTransforms: List<String> = listOf("transform-zones", "transform-names", "transform-scan-lists", "transform-order"),
    /** Where files uploaded for recipe targets are kept, one folder per recipe (ADR-0030; the uploads volume). */
    val fileDir: Path = Path.of("data", "uploads", "recipes"),
    /** The largest file a recipe target accepts; at most the multipart limit. */
    val maxFileSize: DataSize = DataSize.ofMegabytes(5),
)
