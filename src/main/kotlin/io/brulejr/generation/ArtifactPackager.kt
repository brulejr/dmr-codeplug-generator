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

import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Packs a run's files into its ZIP with `report.json` and `report.html` (PLAN.md §5.7). The
 * report is also kept beside the ZIP, so the run's page can show it without opening the ZIP, and
 * so is the codeplug the run wrote, `codeplug.json`, which the ZIP leaves out (ADR-0046).
 */
class ArtifactPackager(private val json: JsonMapper) {

    /** Writes [zipName] in [dir] from the target's [files] (ZIP name to staged file) and returns its path. */
    fun pack(dir: Path, zipName: String, files: Map<String, Path>, report: GenerationReport): Path {
        Files.createDirectories(dir)
        val reportJson = json.writerWithDefaultPrettyPrinter().writeValueAsBytes(report)
        val zip = dir.resolve(zipName)
        ZipOutputStream(Files.newOutputStream(zip)).use { out ->
            fun entry(name: String, bytes: ByteArray) {
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
            files.forEach { (name, file) ->
                out.putNextEntry(ZipEntry(name))
                Files.copy(file, out)
                out.closeEntry()
            }
            entry(REPORT_JSON, reportJson)
            entry(REPORT_HTML, ReportHtml.render(report).toByteArray(Charsets.UTF_8))
        }
        Files.write(dir.resolve(REPORT_JSON), reportJson)
        return zip
    }

    /** Keeps [report] alone in [dir], for a run refused before it wrote anything (ADR-0052). */
    fun writeReport(dir: Path, report: GenerationReport) {
        Files.createDirectories(dir)
        Files.write(dir.resolve(REPORT_JSON), json.writerWithDefaultPrettyPrinter().writeValueAsBytes(report))
    }

    fun readReport(dir: Path): GenerationReport? {
        val file = dir.resolve(REPORT_JSON)
        return if (Files.isRegularFile(file)) json.readValue(Files.readAllBytes(file), GenerationReport::class.java) else null
    }

    /** Keeps [codeplug] beside the ZIP in [dir]. */
    fun writeCodeplug(dir: Path, codeplug: RunCodeplug) {
        Files.createDirectories(dir)
        Files.write(dir.resolve(CODEPLUG_JSON), json.writeValueAsBytes(codeplug))
    }

    /** The codeplug kept in [dir]; null for a run that kept none (an older, failed or expired one). */
    fun readCodeplug(dir: Path): RunCodeplug? {
        val file = dir.resolve(CODEPLUG_JSON)
        return if (Files.isRegularFile(file)) json.readValue(Files.readAllBytes(file), RunCodeplug::class.java) else null
    }

    companion object {
        const val REPORT_JSON = "report.json"
        const val CODEPLUG_JSON = "codeplug.json"
        const val REPORT_HTML = "report.html"

        /** Rejects names a target might write that could leave the ZIP's root or clash with the report. */
        fun checkFileName(name: String) {
            require(name.isNotBlank() && !name.startsWith("/") && name.split('/').none { it == ".." || it.isEmpty() }) {
                "the target wrote a file with an unsafe name: $name"
            }
            require(name != REPORT_JSON && name != REPORT_HTML) { "the target wrote $name, which is the report's name" }
        }
    }
}
