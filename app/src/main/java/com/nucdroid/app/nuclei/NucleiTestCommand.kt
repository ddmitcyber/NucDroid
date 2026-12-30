package com.nucdroid.app.nuclei

import com.nucdroid.app.ai.CommandValidator
import java.io.File

/**
 * Perintah tetap untuk tombol "TES KONEKSI".
 *
 * Sengaja TIDAK memakai -silent, -proxy, -tags, maupun -severity supaya
 * error asli, banner, dan output JSON terlihat apa adanya.
 */
object NucleiTestCommand {

    const val TARGET = "https://example.com"
    const val TEMPLATE_RELATIVE_PATH = "http/technologies/tech-detect.yaml"

    fun findTemplate(templatesDir: File): File? {
        if (!templatesDir.isDirectory) return null
        val direct = File(templatesDir, TEMPLATE_RELATIVE_PATH)
        if (direct.isFile) return direct
        return runCatching {
            templatesDir.walkTopDown().firstOrNull { file ->
                file.isFile && (file.name == "tech-detect.yaml" || file.name == "tech-detect.yml")
            }
        }.getOrNull()
    }

    fun buildTokens(template: File): List<String> = listOf(
        "nuclei",
        "-u",
        TARGET,
        "-t",
        template.absolutePath,
        "-jsonl",
        "-v",
        "-nc",
        "-duc",
        "-ni",
        "-no-stdin",
        "-timeout",
        "10",
        "-retries",
        "1"
    )

    fun display(template: File): String =
        buildTokens(template).joinToString(" ") { CommandValidator.quoteArg(it) }
}
