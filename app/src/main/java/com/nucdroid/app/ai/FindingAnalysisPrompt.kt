package com.nucdroid.app.ai

import com.nucdroid.app.data.local.FindingEntity
import com.nucdroid.app.nuclei.NucleiOutputParser
import java.net.URI

/**
 * Prompt analisis AI per temuan. System prompt mengikuti spesifikasi fitur,
 * user prompt dibangun dari data temuan Room (bukan dari data karangan).
 */
object FindingAnalysisPrompt {

    const val SYSTEM_PROMPT: String =
        "Kamu adalah analis keamanan aplikasi web. Jelaskan temuan scanner berikut dalam Bahasa Indonesia yang jelas untuk pemula yang sedang belajar pentest. Jangan mengarang bukti yang tidak ada di data. Kalau data tidak cukup untuk memastikan kerentanan, katakan terus terang dan jelaskan cara memastikannya. Hanya bahas target yang sudah diuji pengguna, jangan beri instruksi menyerang target lain."

    const val MAX_PROMPT_CHARS = 4000
    const val MAX_CURL_CHARS = 1000

    private const val STRUCTURE_HEADER =
        "Jelaskan temuan ini dengan struktur persis:\n" +
            "## Ringkasan\n" +
            "## Dampak\n" +
            "## Bukti dari Scan\n" +
            "## Cara Reproduksi\n" +
            "## Cara Memperbaiki\n" +
            "## Kemungkinan False Positive\n\n" +
            "Data temuan:"

    fun buildUserPrompt(finding: FindingEntity): String {
        val details = NucleiOutputParser.parseDastDetails(finding.rawJson)
        val host = extractHost(finding.matchedAt)

        val fields = mutableListOf<Pair<String, String>>()
        fun add(label: String, value: String) {
            val trimmed = value.trim()
            if (trimmed.isNotBlank() && !trimmed.equals("null", ignoreCase = true)) {
                fields.add(label to trimmed)
            }
        }

        add("Template", finding.templateId)
        add("Nama", finding.templateName)
        add("Severity", finding.severity)
        add("Target", host)
        add("URL terdampak", finding.matchedAt)
        add("Parameter", details.parameter)
        add("Payload", details.payload)
        add("Deskripsi template", finding.description)
        add("Referensi", finding.reference)
        add("Curl reproduksi dari Nuclei", finding.curl.take(MAX_CURL_CHARS))

        if (fields.isEmpty()) {
            return STRUCTURE_HEADER + "\n- Template: (tidak ada data)"
        }

        val working = fields.map { it.first to it.second }.toMutableList()
        var prompt = render(working)
        var guard = 0
        while (prompt.length > MAX_PROMPT_CHARS && guard < 60) {
            guard++
            val longestIndex = working.indices
                .filter { working[it].second.length > 1 }
                .maxByOrNull { working[it].second.length }
                ?: break
            val overflow = prompt.length - MAX_PROMPT_CHARS
            val current = working[longestIndex].second
            val keep = (current.length - overflow - 3).coerceAtLeast(1)
            if (keep >= current.length) break
            working[longestIndex] = working[longestIndex].first to (current.take(keep) + "...")
            prompt = render(working)
        }
        return prompt.take(MAX_PROMPT_CHARS)
    }

    fun buildFullPrompt(finding: FindingEntity): String {
        return SYSTEM_PROMPT + "\n\n" + buildUserPrompt(finding)
    }

    private fun render(fields: List<Pair<String, String>>): String {
        return buildString {
            append(STRUCTURE_HEADER)
            append('\n')
            fields.forEach { (label, value) ->
                append("- ")
                append(label)
                append(": ")
                append(value)
                append('\n')
            }
        }.trimEnd()
    }

    fun extractHost(url: String): String {
        val raw = url.trim()
        if (raw.isBlank()) return ""
        val candidate = if (raw.contains("://")) raw else "http://$raw"
        val host = runCatching { URI(candidate).host }.getOrNull()
        if (!host.isNullOrBlank()) return host
        return raw.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
    }
}
