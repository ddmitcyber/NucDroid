package com.nucdroid.app.nuclei

import com.nucdroid.app.data.local.ParsedFinding
import org.json.JSONArray
import org.json.JSONObject

object NucleiOutputParser {

    private val severityRegex = Regex("\\[(critical|high|medium|low|info)]", RegexOption.IGNORE_CASE)
    private val nucleiDurationRegex = Regex(
        "Scan completed in\\s+([0-9]+(?:\\.[0-9]+)?)\\s*(ns|us|µs|μs|ms|s)\\b",
        RegexOption.IGNORE_CASE
    )

    /**
     * Mengambil durasi scan internal Nuclei dari log seperti
     * "Scan completed in 114.345307ms. 1 matches found." -> 114 ms.
     */
    fun parseNucleiDurationMs(line: String): Long? {
        val match = nucleiDurationRegex.find(line) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        val unit = match.groupValues[2].lowercase()
        val ms = when (unit) {
            "ns" -> value / 1_000_000.0
            "us", "µs", "μs" -> value / 1_000.0
            "ms" -> value
            "s" -> value * 1_000.0
            else -> return null
        }
        return ms.coerceAtLeast(0.0).toLong()
    }

    fun parseJsonObject(line: String): JSONObject? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("{")) return null
        return runCatching { JSONObject(trimmed) }.getOrNull()
    }

    fun isValidJson(line: String): Boolean = parseJsonObject(line) != null

    fun parseFinding(line: String): ParsedFinding? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val obj = parseJsonObject(trimmed) ?: return null

        val templateId = obj.optString("template-id")
            .ifBlank { obj.optString("templateID") }
            .ifBlank { obj.optString("template") }
        val info = obj.optJSONObject("info")
        val templateName = info?.optString("name").orEmpty().ifBlank { templateId }
        if (templateId.isBlank() && templateName.isBlank()) return null

        val severity = normalizeSeverity(info?.optString("severity").orEmpty())
        val matchedAt = obj.optString("matched-at")
            .ifBlank { obj.optString("matched") }
            .ifBlank { obj.optString("host") }
            .ifBlank { obj.optString("ip") }

        val extracted = buildList {
            val array = obj.optJSONArray("extracted-results")
            if (array != null) {
                for (i in 0 until array.length()) add(array.optString(i))
            }
            val single = obj.optString("extracted")
            if (single.isNotBlank()) add(single)
            val matcherName = obj.optString("matcher-name")
            if (matcherName.isNotBlank()) add("matcher: $matcherName")
        }.filter { it.isNotBlank() }.distinct().joinToString("\n")

        val reference = readStringList(info?.opt("reference"))
        val description = info?.optString("description").orEmpty()

        return ParsedFinding(
            templateId = templateId,
            templateName = templateName,
            severity = severity,
            matchedAt = matchedAt.ifBlank { "-" },
            extracted = extracted,
            curl = obj.optString("curl-command"),
            description = description,
            reference = reference,
            timestamp = obj.optString("timestamp"),
            rawJson = trimmed
        )
    }

    fun severityOf(line: String): String? {
        parseFinding(line)?.let { return it.severity }
        severityRegex.find(line)?.let { return it.groupValues[1].lowercase() }
        val lower = line.lowercase()
        if (lower.contains("panic") || lower.contains("fatal") || lower.contains("error")) return "error"
        return null
    }

    fun formatTerminalLine(finding: ParsedFinding): String {
        val extracted = finding.extracted.lineSequence().firstOrNull()?.take(120).orEmpty()
        return buildString {
            append("[")
            append(finding.severity.uppercase())
            append("] ")
            append(finding.templateId.ifBlank { finding.templateName })
            append(" -> ")
            append(finding.matchedAt)
            if (extracted.isNotBlank()) {
                append(" | ")
                append(extracted)
            }
        }
    }

    fun normalizeSeverity(raw: String): String {
        val value = raw.trim().lowercase()
        return when (value) {
            "critical", "high", "medium", "low", "info" -> value
            "informational" -> "info"
            "unknown", "" -> "info"
            else -> "info"
        }
    }

    private fun readStringList(value: Any?): String {
        return when (value) {
            null -> ""
            is JSONArray -> (0 until value.length())
                .mapNotNull { index -> value.optString(index).takeIf { it.isNotBlank() } }
                .joinToString("\n")
            is String -> value
            else -> value.toString()
        }
    }
}
