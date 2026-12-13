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

import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Keeps the files uploaded for recipe targets on disk (ADR-0030), at
 * `<fileDir>/<recipe>/<target and key>/<name>`: one file per target and key, replaced by
 * the next upload and removed with its target or recipe.
 */
class RecipeFileStore(private val fileDir: Path, private val maxSize: Long) {

    /**
     * Copies [input] in as [name] for [target]'s [key], replacing the earlier file, and returns
     * its path relative to the file folder with its size.
     *
     * @throws IllegalArgumentException if it is empty or larger than the limit
     */
    fun store(recipeId: Long, target: String, key: String, name: String, input: InputStream): Pair<String, Long> {
        val dir = Files.createDirectories(dir(recipeId, target, key))
        val part = dir.resolve(".upload.part")
        val size = try {
            Files.newOutputStream(part).use { out -> copy(input, out) }
        } catch (e: IllegalArgumentException) {
            Files.deleteIfExists(part)
            throw e
        }
        val path = dir.resolve(name)
        Files.move(part, path, StandardCopyOption.REPLACE_EXISTING)
        Files.list(dir).use { files -> files.filter { it != path }.forEach(Files::delete) }
        return fileDir.relativize(path).toString() to size
    }

    /** The stored file [relative] names, or null when it has gone missing. */
    fun resolve(relative: String): Path? = fileDir.resolve(relative).normalize().takeIf { it.startsWith(fileDir.normalize()) && Files.isRegularFile(it) }

    fun deleteFile(recipeId: Long, target: String, key: String) = deleteTree(dir(recipeId, target, key))

    fun deleteRecipe(recipeId: Long) = deleteTree(fileDir.resolve(recipeId.toString()))

    private fun dir(recipeId: Long, target: String, key: String): Path =
        fileDir.resolve(recipeId.toString()).resolve(safe("$target-$key"))

    private fun copy(input: InputStream, out: OutputStream): Long {
        val buffer = ByteArray(BUFFER)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            require(total <= maxSize) { "the file must be at most ${maxSize / MB} MB" }
            out.write(buffer, 0, read)
        }
        require(total > 0) { "the file is empty" }
        return total
    }

    private fun deleteTree(dir: Path) {
        if (!Files.exists(dir)) return
        Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
    }

    companion object {
        private const val BUFFER = 64 * 1024
        private const val MB = 1024 * 1024

        /** A file or folder name made of letters, digits, dots, hyphens and underscores only. */
        fun safe(name: String?): String {
            val base = name.orEmpty().substringAfterLast('/').substringAfterLast('\\')
            return base.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.').take(100).ifEmpty { "upload" }
        }
    }
}
