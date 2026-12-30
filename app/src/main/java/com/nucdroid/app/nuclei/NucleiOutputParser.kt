package com.nucdroid.app.nuclei

import com.nucdroid.app.data.local.ParsedFinding
import org.json.JSONArray
import org.json.JSONObject

data class DastDetails(
    val isFuzzing: Boolean = false,
    val parameter: String = "",
    val payload: String = "",
    val method: String = ""
) {
    val hasData: Boolean get() = parameter.isNotBlank() || payload.isNotBlank()
}

object NucleiOutputParser {

    private val severityRegex = Regex("\\[(critical|high|medium|low|info)]", RegexOption.IGNORE_CASE)
    private val nucleiDurationRegex = Regex(
        "Scan completed in\\s+([0-9][0-9.,]*(?:ns|us|µs|μs|ms|s|m|h)(?:[0-9][0-9.,]*(?:ns|us|µs|μs|ms|s|m|h))*)",
        RegexOption.IGNORE_CASE
    )
    private val durationPartRegex = Regex(
        "([0-9]+(?:[.,][0-9]+)?)(ns|us|µs|μs|ms|s|m|h)",
        RegexOption.IGNORE_CASE
    )
    private val executingTemplatesRegex = Regex(
        "executing\\s+(\\d+)\\s+(?:signed\\s+)?templates",
        RegexOption.IGNORE_CASE
    )
    private val loadedTemplatesRegex = Regex(
        "templates loaded for current scan:\\s*(\\d+)",
        RegexOption.IGNORE_CASE
    )
    private val httpConnectionsRegex = Regex(
        "http connections:\\s*(\\d+)",
        RegexOption.IGNORE_CASE
    )
    private val templatesVersionRegex = Regex(
        "Nuclei Templates Version:\\s*v?([0-9][^\\s]*)",
        RegexOption.IGNORE_CASE
    )

    /**
     * Jumlah koneksi HTTP dari log akhir Nuclei, mis.
     * "[INF] HTTP connections: 112 total, 14 new, 98 reused (87.5%)".
     */
    fun parseHttpConnections(line: String): Int? =
        httpConnectionsRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()

    /** Versi template Nuclei dari log startup, mis. "[INF] Nuclei Templates Version: v10.4.1". */
    fun parseTemplatesVersion(line: String): String? =
        templatesVersionRegex.find(line)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }

    /**
     * Jumlah template yang benar-benar dieksekusi Nuclei, diambil dari baris
     * log "[INF] Executing 53 signed templates from ..." (atau fallback
     * "Templates loaded for current scan: N").
     */
    fun parseExecutedTemplates(line: String): Int? {
        executingTemplatesRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return loadedTemplatesRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()
    }

    /**
     * Mengambil durasi scan internal Nuclei dari log Go duration, misalnya
     * "Scan completed in 114.345307ms." -> 114 ms,
     * "Scan completed in 10.1s." -> 10100 ms,
     * "Scan completed in 1m." -> 60000 ms,
     * "Scan completed in 1m30s." -> 90000 ms,
     * "Scan completed in 2m5.5s." -> 125500 ms.
     */
    fun parseNucleiDurationMs(line: String): Long? {
        val match = nucleiDurationRegex.find(line) ?: return null
        return parseGoDurationMs(match.groupValues[1])
    }

    /** Parser Go duration (rangkaian angka+unit: ns, us, ms, s, m, h). */
    fun parseGoDurationMs(text: String): Long? {
        var totalMs = 0.0
        var matched = false
        durationPartRegex.findAll(text.lowercase()).forEach { part ->
            matched = true
            val value = part.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@forEach
            val unitMs = when (part.groupValues[2]) {
                "ns" -> 1.0 / 1_000_000.0
                "us", "µs", "μs" -> 1.0 / 1_000.0
                "ms" -> 1.0
                "s" -> 1_000.0
                "m" -> 60_000.0
                "h" -> 3_600_000.0
                else -> 0.0
            }
            totalMs += value * unitMs
        }
        if (!matched) return null
        return totalMs.coerceAtLeast(0.0).toLong()
    }

    /**
     * Menerima JSON dengan spasi/BOM di awal dan berusaha menyelamatkan baris
     * yang terpotong (mis. proses dihentikan saat baris belum lengkap).
     */
    fun parseJsonObject(line: String): JSONObject? {
        var trimmed = line.trim().trimStart('\uFEFF').trim()
        if (trimmed.isEmpty()) return null
        val firstBrace = trimmed.indexOf('{')
        if (firstBrace < 0) return null
        if (firstBrace > 0) trimmed = trimmed.substring(firstBrace)
        runCatching { JSONObject(trimmed) }.getOrNull()?.let { return it }
        // Coba potong sampai '}' terakhir yang valid.
        val lastBrace = trimmed.lastIndexOf('}')
        if (lastBrace > 0 && lastBrace < trimmed.length - 1) {
            runCatching { JSONObject(trimmed.substring(0, lastBrace + 1)) }.getOrNull()?.let { return it }
        }
        // Coba lengkapi kurung kurawal yang hilang karena terpotong.
        val missing = missingClosingBraces(trimmed)
        if (missing > 0) {
            runCatching { JSONObject(trimmed + "}".repeat(missing)) }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun missingClosingBraces(json: String): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in json) {
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (inString) continue
            if (ch == '{') depth++
            if (ch == '}') depth--
        }
        return depth.coerceAtLeast(0)
    }

    fun isValidJson(line: String): Boolean = parseJsonObject(line) != null

    fun parseFinding(line: String): ParsedFinding? {
        val trimmed = line.trim()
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

    /**
     * Detail khusus temuan DAST/fuzzing dari JSON Nuclei:
     * fuzzing-parameter / fuzzing_parameter, fuzzing-method, dan payload dari
     * fuzzing-payload, extracted-results/extracted, atau nilai parameter di
     * matched-at bila payload tidak tersedia sebagai field terpisah.
     */
    fun parseDastDetails(rawJson: String): DastDetails {
        val obj = parseJsonObject(rawJson) ?: return DastDetails()
        val parameter = firstNonBlank(obj, "fuzzing-parameter", "fuzzing_parameter", "parameter", "param")
        val method = firstNonBlank(obj, "fuzzing-method", "fuzzing_method", "method")
        var payload = firstNonBlank(obj, "fuzzing-payload", "fuzzing_payload", "payload")
        if (payload.isBlank()) {
            payload = extractPayloadFromJson(obj)
        }
        if (payload.isBlank() && parameter.isNotBlank()) {
            payload = queryValueOf(
                obj.optString("matched-at").ifBlank { obj.optString("matched") },
                parameter
            )
        }
        val isFuzzing = obj.optBoolean("is_fuzzing_result", false) ||
            obj.has("fuzzing-parameter") || obj.has("fuzzing_parameter") ||
            obj.has("fuzzing-method") || obj.has("fuzzing_method") ||
            obj.has("fuzzing-payload") || obj.has("fuzzing_payload")
        return DastDetails(
            isFuzzing = isFuzzing,
            parameter = parameter,
            payload = payload,
            method = method
        )
    }

    private fun firstNonBlank(obj: JSONObject, vararg keys: String): String {
        keys.forEach { key ->
            val value = obj.optString(key).trim()
            if (value.isNotBlank() && !value.equals("null", ignoreCase = true)) return value
        }
        return ""
    }

    private fun extractPayloadFromJson(obj: JSONObject): String {
        val results = mutableListOf<String>()
        val array = obj.optJSONArray("extracted-results")
        if (array != null) {
            for (i in 0 until array.length()) {
                val item = array.optString(i).trim()
                if (item.isNotBlank()) results.add(item)
            }
        }
        if (results.isEmpty()) {
            val single = obj.optString("extracted").trim()
            if (single.isNotBlank()) results.add(single)
        }
        return results
            .filterNot { it.startsWith("matcher:", ignoreCase = true) }
            .joinToString("\n")
    }

    private fun queryValueOf(url: String, parameter: String): String {
        if (url.isBlank()) return ""
        val query = url.substringAfter('?', "")
        if (query.isBlank()) return ""
        return query.split('&')
            .map { it.substringBefore('=') to it.substringAfter('=', "") }
            .firstOrNull { (name, _) -> name.equals(parameter, ignoreCase = true) }
            ?.second
            .orEmpty()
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
