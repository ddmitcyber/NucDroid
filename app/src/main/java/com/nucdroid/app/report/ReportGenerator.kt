package com.nucdroid.app.report

import com.nucdroid.app.data.local.FindingAnalysisEntity
import com.nucdroid.app.data.local.FindingEntity
import com.nucdroid.app.data.local.ScanEntity
import com.nucdroid.app.nuclei.NucleiOutputParser
import com.nucdroid.app.nuclei.TemplatePreset
import com.nucdroid.app.ui.components.MarkdownBlock
import com.nucdroid.app.ui.components.MarkdownInline
import com.nucdroid.app.ui.components.SimpleMarkdown
import com.nucdroid.app.viewmodel.groupFindings
import com.nucdroid.app.viewmodel.matcherLabel
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ReportFormat(
    val extension: String,
    val mimeType: String,
    val label: String
) {
    HTML("html", "text/html", "HTML"),
    MARKDOWN("md", "text/markdown", "Markdown"),
    JSON("json", "application/json", "JSON")
}

data class ReportData(
    val scan: ScanEntity,
    val findings: List<FindingEntity>,
    val analyses: Map<Long, FindingAnalysisEntity>,
    val generatedAt: Long,
    val appVersion: String,
    /** Hanya untuk verifikasi akhir agar API Key tidak pernah ikut tertulis. */
    val apiKey: String = ""
)

/**
 * Generator laporan mandiri (HTML, Markdown, JSON) dari data Room. Semua teks
 * temuan dan analisis AI di-escape; header sensitif, cookie, path internal,
 * dan API Key disaring sebelum konten dikembalikan.
 */
object ReportGenerator {

    const val APP_NAME = "NucDroid"
    const val REPORT_TITLE = "Laporan Pemindaian Keamanan"

    private val SEVERITIES = listOf("critical", "high", "medium", "low", "info")

    private val SENSITIVE_KEYS = setOf(
        "cookie", "set-cookie", "authorization", "proxy-authorization",
        "x-api-key", "api-key", "apikey", "x-auth-token", "password", "passwd"
    )

    private val sensitiveHeaderLine = Regex(
        "^(\\s*(?:cookie|set-cookie|authorization|proxy-authorization|x-api-key|api-key|x-auth-token)\\s*:).*$",
        RegexOption.IGNORE_CASE
    )
    private val curlSensitiveHeader = Regex(
        "(?i)(-H\\s+)(['\"])(?:cookie|authorization|proxy-authorization|x-api-key|api-key|x-auth-token)\\s*:[^'\"]*\\2"
    )
    private val internalPath = Regex(
        "/(?:data/(?:user/\\d+|data|app)|storage/emulated/0/Android/data)/[^\\s\"'<>]+"
    )
    private val bearerToken = Regex("(?i)Bearer\\s+[A-Za-z0-9._\\-]{8,}")

    fun generate(data: ReportData, format: ReportFormat): String {
        val content = when (format) {
            ReportFormat.HTML -> generateHtml(data)
            ReportFormat.MARKDOWN -> generateMarkdown(data)
            ReportFormat.JSON -> generateJson(data)
        }
        verifySafe(content, data.apiKey)
        return content
    }

    fun defaultFileName(scan: ScanEntity, format: ReportFormat, now: Long): String {
        val host = hostFromTarget(scan.target)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(now))
        return "NucDroid_${host}_${stamp}.${format.extension}"
    }

    fun hostFromTarget(target: String): String {
        val raw = target.trim()
        if (raw.isBlank()) return "target"
        val candidate = if (raw.contains("://")) raw else "http://$raw"
        val host = runCatching { URI(candidate).host }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: raw.substringAfter("://").substringBefore('/').substringBefore('?')
                .substringBefore('#').substringBefore(':')
        return host.replace(Regex("[^A-Za-z0-9.-]"), "_")
            .trim('_', '.')
            .ifBlank { "target" }
    }

    fun escapeHtml(value: String): String = buildString(value.length + 16) {
        value.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    fun sanitizeText(value: String, apiKey: String): String {
        if (value.isEmpty()) return value
        var out = value
        val key = apiKey.trim()
        if (key.isNotEmpty()) out = out.replace(key, "[REDACTED]")
        out = curlSensitiveHeader.replace(out) { match ->
            val quote = match.groupValues[2]
            match.groupValues[1] + quote + "[REDACTED]" + quote
        }
        out = out.lines().joinToString("\n") { line ->
            if (sensitiveHeaderLine.matches(line)) {
                line.substringBefore(':') + ": [REDACTED]"
            } else {
                line
            }
        }
        out = bearerToken.replace(out, "Bearer [REDACTED]")
        out = internalPath.replace(out, "[path internal disembunyikan]")
        return out
    }

    private fun sanitizeRawJson(rawJson: String, apiKey: String): Any? {
        val parsed = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return sanitizeText(rawJson, apiKey)
        return sanitizeJsonValue(parsed, apiKey)
    }

    private fun sanitizeJsonValue(value: Any?, apiKey: String): Any? {
        return when (value) {
            is JSONObject -> {
                val out = JSONObject()
                val keys = value.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val child = value.opt(key)
                    if (key.lowercase() in SENSITIVE_KEYS) {
                        out.put(key, "[REDACTED]")
                    } else {
                        out.put(key, sanitizeJsonValue(child, apiKey))
                    }
                }
                out
            }
            is JSONArray -> {
                val out = JSONArray()
                for (i in 0 until value.length()) {
                    out.put(sanitizeJsonValue(value.opt(i), apiKey))
                }
                out
            }
            is String -> sanitizeText(value, apiKey)
            else -> value
        }
    }

    private fun verifySafe(content: String, apiKey: String) {
        val key = apiKey.trim()
        if (key.isNotEmpty() && content.contains(key)) {
            throw SecurityException("Laporan dibatalkan: API Key terdeteksi di dalam konten laporan.")
        }
    }

    // ---------------------------------------------------------------- HTML

    private fun generateHtml(data: ReportData): String {
        val key = data.apiKey
        val scan = data.scan
        val findings = data.findings
        val groups = groupFindings(findings)
        val counts = severityCounts(findings)
        val preset = presetLabel(scan)
        val generated = formatTime(data.generatedAt)
        val models = aiModels(data.analyses)
        val sb = StringBuilder()

        sb.append("<!DOCTYPE html>\n<html lang=\"id\">\n<head>\n")
        sb.append("<meta charset=\"utf-8\">\n")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        sb.append("<title>").append(escapeHtml(REPORT_TITLE)).append(" — ")
            .append(APP_NAME).append("</title>\n")
        sb.append("<style>\n").append(HTML_CSS).append("</style>\n</head>\n<body>\n<div class=\"wrap\">\n")
        sb.append("<header class=\"hero\">\n")
        sb.append("<h1>").append(escapeHtml(REPORT_TITLE)).append("</h1>\n")
        sb.append("<p class=\"brand\">Dibuat otomatis oleh <strong>").append(APP_NAME)
            .append("</strong> memakai Nuclei</p>\n")
        sb.append("</header>\n")

        // Info scan
        sb.append("<section class=\"card\">\n<h2>Informasi Scan</h2>\n<table class=\"kv\">\n")
        kvRow(sb, "Target", sanitizeText(scan.target, key))
        kvRow(sb, "Preset", preset)
        kvRow(sb, "Waktu mulai", formatTime(scan.createdAt))
        kvRow(sb, "Durasi", formatDurationMs(scan.durationMs))
        kvRow(sb, "Jumlah template dieksekusi", if (scan.executedTemplates > 0) scan.executedTemplates.toString() else "-")
        kvRow(sb, "HTTP connections", if (scan.httpConnections > 0) scan.httpConnections.toString() else "-")
        kvRow(sb, "Status", scan.status)
        kvRow(sb, "Versi template", scan.templateVersion.ifBlank { "-" })
        kvRow(sb, "Jumlah temuan", findings.size.toString())
        sb.append("</table>\n</section>\n")

        // Severity summary
        sb.append("<section class=\"card\">\n<h2>Ringkasan Severity</h2>\n")
        sb.append("<table class=\"sev-table\">\n<thead><tr><th>Severity</th><th>Jumlah</th></tr></thead>\n<tbody>\n")
        SEVERITIES.forEach { sev ->
            sb.append("<tr><td><span class=\"badge sev-").append(sev).append("\">")
                .append(sev.uppercase()).append("</span></td><td>")
                .append(counts[sev] ?: 0).append("</td></tr>\n")
        }
        sb.append("</tbody>\n</table>\n</section>\n")

        sb.append("<h2 class=\"section-title\">Daftar Temuan</h2>\n")
        if (findings.isEmpty()) {
            sb.append("<section class=\"card\">\n")
            sb.append("<p><strong>Tidak ada temuan.</strong></p>\n")
            sb.append("<p>").append(escapeHtml(zeroExplanation(scan))).append("</p>\n")
            sb.append("</section>\n")
        } else {
            groups.forEach { group ->
                val first = group.findings.firstOrNull()
                val firstDetails = first?.let { NucleiOutputParser.parseDastDetails(it.rawJson) }
                sb.append("<section class=\"card finding\">\n")
                sb.append("<div class=\"finding-head\">")
                sb.append("<span class=\"badge sev-").append(escapeHtml(group.severity.lowercase())).append("\">")
                    .append(escapeHtml(group.severity.uppercase())).append("</span>")
                sb.append("<h3>").append(escapeHtml(sanitizeText(group.templateName, key))).append("</h3>")
                sb.append("</div>\n")
                sb.append("<p class=\"mono template-id\">").append(escapeHtml(sanitizeText(group.templateId, key))).append("</p>\n")
                sb.append("<p><span class=\"label\">URL terdampak:</span> <code>")
                    .append(escapeHtml(sanitizeText(group.matchedAt, key))).append("</code></p>\n")

                if (group.findings.size > 1) {
                    sb.append("<p><span class=\"label\">Matcher (").append(group.findings.size).append("):</span></p>\n")
                    sb.append("<ul class=\"matchers\">\n")
                    group.findings.forEach { finding ->
                        val label = matcherLabel(finding).ifBlank { "-" }
                        val details = NucleiOutputParser.parseDastDetails(finding.rawJson)
                        sb.append("<li><code>").append(escapeHtml(sanitizeText(label, key))).append("</code>")
                        if (details.parameter.isNotBlank()) {
                            sb.append(" <span class=\"muted\">parameter: ")
                                .append(escapeHtml(sanitizeText(details.parameter, key))).append("</span>")
                        }
                        sb.append("</li>\n")
                    }
                    sb.append("</ul>\n")
                } else if (first != null && firstDetails != null) {
                    appendHtmlParamPayload(sb, firstDetails.parameter, firstDetails.payload, key)
                }

                val descriptionFinding = group.findings.firstOrNull { it.description.isNotBlank() }
                val referenceFinding = group.findings.firstOrNull { it.reference.isNotBlank() }
                val curlFinding = group.findings.firstOrNull { it.curl.isNotBlank() }
                if (descriptionFinding != null) {
                    sb.append("<p><span class=\"label\">Deskripsi:</span> ")
                        .append(escapeHtml(sanitizeText(descriptionFinding.description, key))).append("</p>\n")
                }
                if (referenceFinding != null) {
                    sb.append("<p><span class=\"label\">Referensi:</span> ")
                        .append(renderReferences(referenceFinding.reference, key)).append("</p>\n")
                }
                if (curlFinding != null) {
                    sb.append("<p class=\"label\">Curl reproduksi:</p>\n")
                    sb.append("<pre><code>").append(escapeHtml(sanitizeText(curlFinding.curl, key)))
                        .append("</code></pre>\n")
                }

                val analysesInGroup = group.findings.mapNotNull { finding ->
                    data.analyses[finding.id]?.let { finding to it }
                }
                if (analysesInGroup.isNotEmpty()) {
                    analysesInGroup.forEach { (finding, analysis) ->
                        if (group.findings.size > 1) {
                            sb.append("<h4>Analisis AI — ")
                                .append(escapeHtml(sanitizeText(matcherLabel(finding).ifBlank { "-" }, key)))
                                .append("</h4>\n")
                        } else {
                            sb.append("<h4>Analisis AI</h4>\n")
                        }
                        sb.append("<div class=\"md\">\n")
                            .append(markdownToHtml(analysis.analysis, key))
                            .append("</div>\n")
                        sb.append("<p class=\"muted\">Model: ")
                            .append(escapeHtml(sanitizeText(analysis.model.ifBlank { "-" }, key)))
                            .append("</p>\n")
                    }
                } else {
                    sb.append("<p class=\"muted\">Analisis AI belum dibuat untuk temuan ini.</p>\n")
                }
                sb.append("</section>\n")
            }
        }

        // Closing note
        sb.append("<section class=\"card note\">\n<h2>Catatan</h2>\n<ul>\n")
        sb.append("<li>Laporan ini dibuat otomatis oleh ").append(APP_NAME)
            .append(" memakai Nuclei.</li>\n")
        sb.append("<li>Hasil scanner perlu verifikasi manual sebelum dijadikan kesimpulan akhir.</li>\n")
        sb.append("<li>Pengujian hanya boleh dilakukan pada target yang dimiliki atau yang sudah mendapat izin tertulis.</li>\n")
        sb.append("</ul>\n</section>\n")

        sb.append("<footer class=\"footer\">\n")
        sb.append("<p>Dibuat: ").append(escapeHtml(generated)).append("</p>\n")
        if (models.isNotBlank()) {
            sb.append("<p>Model AI: ").append(escapeHtml(sanitizeText(models, key))).append("</p>\n")
        }
        sb.append("<p>").append(APP_NAME).append(" v").append(escapeHtml(data.appVersion)).append("</p>\n")
        sb.append("</footer>\n</div>\n</body>\n</html>\n")
        return sb.toString()
    }

    private fun appendHtmlParamPayload(
        sb: StringBuilder,
        parameter: String,
        payload: String,
        apiKey: String
    ) {
        if (parameter.isNotBlank()) {
            sb.append("<p><span class=\"label\">Parameter:</span> <code>")
                .append(escapeHtml(sanitizeText(parameter, apiKey))).append("</code></p>\n")
        }
        if (payload.isNotBlank()) {
            sb.append("<p class=\"label\">Payload:</p>\n<pre><code>")
                .append(escapeHtml(sanitizeText(payload, apiKey))).append("</code></pre>\n")
        }
    }

    private fun kvRow(sb: StringBuilder, label: String, value: String) {
        sb.append("<tr><th>").append(escapeHtml(label)).append("</th><td>")
            .append(escapeHtml(value)).append("</td></tr>\n")
    }

    private fun renderReferences(reference: String, apiKey: String): String {
        val tokens = sanitizeText(reference, apiKey).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return "-"
        return tokens.joinToString("<br>") { token ->
            if (token.startsWith("http://", ignoreCase = true) ||
                token.startsWith("https://", ignoreCase = true)
            ) {
                val escaped = escapeHtml(token)
                "<a href=\"$escaped\" rel=\"noopener noreferrer\">$escaped</a>"
            } else {
                escapeHtml(token)
            }
        }
    }

    private fun markdownToHtml(markdown: String, apiKey: String): String {
        val blocks = SimpleMarkdown.parse(markdown)
        val sb = StringBuilder()
        var openList: String? = null
        fun closeList() {
            openList?.let {
                sb.append("</").append(it).append(">\n")
                openList = null
            }
        }
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    closeList()
                    sb.append("<h5>").append(inlineHtml(block.text, apiKey)).append("</h5>\n")
                }
                is MarkdownBlock.Bullet -> {
                    if (openList != "ul") {
                        closeList()
                        sb.append("<ul>\n")
                        openList = "ul"
                    }
                    sb.append("<li>").append(inlineHtml(block.text, apiKey)).append("</li>\n")
                }
                is MarkdownBlock.Numbered -> {
                    if (openList != "ol") {
                        closeList()
                        sb.append("<ol>\n")
                        openList = "ol"
                    }
                    sb.append("<li>").append(inlineHtml(block.text, apiKey)).append("</li>\n")
                }
                is MarkdownBlock.Code -> {
                    closeList()
                    sb.append("<pre><code>")
                        .append(escapeHtml(sanitizeText(block.code, apiKey)))
                        .append("</code></pre>\n")
                }
                is MarkdownBlock.Paragraph -> {
                    closeList()
                    sb.append("<p>").append(inlineHtml(block.text, apiKey)).append("</p>\n")
                }
            }
        }
        closeList()
        return sb.toString()
    }

    private fun inlineHtml(text: String, apiKey: String): String {
        return SimpleMarkdown.parseInline(text).joinToString("") { part ->
            when (part) {
                is MarkdownInline.Text -> escapeHtml(sanitizeText(part.text, apiKey))
                is MarkdownInline.Bold -> "<strong>" + escapeHtml(sanitizeText(part.text, apiKey)) + "</strong>"
                is MarkdownInline.Italic -> "<em>" + escapeHtml(sanitizeText(part.text, apiKey)) + "</em>"
                is MarkdownInline.Code -> "<code>" + escapeHtml(sanitizeText(part.text, apiKey)) + "</code>"
            }
        }
    }

    // ------------------------------------------------------------ Markdown

    private fun generateMarkdown(data: ReportData): String {
        val key = data.apiKey
        val scan = data.scan
        val findings = data.findings
        val groups = groupFindings(findings)
        val counts = severityCounts(findings)
        val sb = StringBuilder()

        sb.append("# ").append(REPORT_TITLE).append(" — ").append(APP_NAME).append("\n\n")
        sb.append("Dibuat otomatis oleh ").append(APP_NAME).append(" memakai Nuclei.\n\n")

        sb.append("## Informasi Scan\n\n")
        sb.append("| Item | Nilai |\n|---|---|\n")
        mdRow(sb, "Target", sanitizeText(scan.target, key))
        mdRow(sb, "Preset", presetLabel(scan))
        mdRow(sb, "Waktu mulai", formatTime(scan.createdAt))
        mdRow(sb, "Durasi", formatDurationMs(scan.durationMs))
        mdRow(sb, "Jumlah template dieksekusi", if (scan.executedTemplates > 0) scan.executedTemplates.toString() else "-")
        mdRow(sb, "HTTP connections", if (scan.httpConnections > 0) scan.httpConnections.toString() else "-")
        mdRow(sb, "Status", scan.status)
        mdRow(sb, "Versi template", scan.templateVersion.ifBlank { "-" })
        mdRow(sb, "Jumlah temuan", findings.size.toString())
        sb.append("\n")

        sb.append("## Ringkasan Severity\n\n")
        sb.append("| Severity | Jumlah |\n|---|---|\n")
        SEVERITIES.forEach { sev ->
            sb.append("| ").append(sev.uppercase()).append(" | ").append(counts[sev] ?: 0).append(" |\n")
        }
        sb.append("\n")

        sb.append("## Daftar Temuan\n\n")
        if (findings.isEmpty()) {
            sb.append("Tidak ada temuan.\n\n")
            sb.append(zeroExplanation(scan)).append("\n\n")
        } else {
            groups.forEachIndexed { index, group ->
                val first = group.findings.firstOrNull()
                sb.append("### ").append(index + 1).append(". [")
                    .append(group.severity.uppercase()).append("] ")
                    .append(sanitizeText(group.templateName, key)).append("\n\n")
                sb.append("- **Template ID:** `").append(sanitizeText(group.templateId, key)).append("`\n")
                sb.append("- **Severity:** ").append(group.severity.uppercase()).append("\n")
                sb.append("- **URL terdampak:** `").append(sanitizeText(group.matchedAt, key)).append("`\n")
                if (group.findings.size == 1 && first != null) {
                    val details = NucleiOutputParser.parseDastDetails(first.rawJson)
                    if (details.parameter.isNotBlank()) {
                        sb.append("- **Parameter:** `").append(sanitizeText(details.parameter, key)).append("`\n")
                    }
                    if (details.payload.isNotBlank()) {
                        sb.append("- **Payload:**\n\n```\n")
                            .append(sanitizeText(details.payload, key)).append("\n```\n")
                    }
                }
                sb.append("\n")
                if (group.findings.size > 1) {
                    sb.append("**Matcher (").append(group.findings.size).append("):**\n\n")
                    group.findings.forEach { finding ->
                        val label = matcherLabel(finding).ifBlank { "-" }
                        val details = NucleiOutputParser.parseDastDetails(finding.rawJson)
                        sb.append("- `").append(sanitizeText(label, key)).append("`")
                        if (details.parameter.isNotBlank()) {
                            sb.append(" — parameter: `")
                                .append(sanitizeText(details.parameter, key)).append("`")
                        }
                        sb.append("\n")
                    }
                    sb.append("\n")
                }
                val descriptionFinding = group.findings.firstOrNull { it.description.isNotBlank() }
                val referenceFinding = group.findings.firstOrNull { it.reference.isNotBlank() }
                val curlFinding = group.findings.firstOrNull { it.curl.isNotBlank() }
                if (descriptionFinding != null) {
                    sb.append("**Deskripsi:** ")
                        .append(sanitizeText(descriptionFinding.description, key)).append("\n\n")
                }
                if (referenceFinding != null) {
                    sb.append("**Referensi:**\n\n")
                    sanitizeText(referenceFinding.reference, key).lines().filter { it.isNotBlank() }.forEach {
                        sb.append("- ").append(it.trim()).append("\n")
                    }
                    sb.append("\n")
                }
                if (curlFinding != null) {
                    sb.append("**Curl reproduksi:**\n\n```bash\n")
                        .append(sanitizeText(curlFinding.curl, key)).append("\n```\n\n")
                }
                val analysesInGroup = group.findings.mapNotNull { finding ->
                    data.analyses[finding.id]?.let { finding to it }
                }
                if (analysesInGroup.isNotEmpty()) {
                    analysesInGroup.forEach { (finding, analysis) ->
                        if (group.findings.size > 1) {
                            sb.append("#### Analisis AI — ")
                                .append(sanitizeText(matcherLabel(finding).ifBlank { "-" }, key))
                                .append("\n\n")
                        } else {
                            sb.append("#### Analisis AI\n\n")
                        }
                        sb.append(sanitizeText(analysis.analysis, key)).append("\n\n")
                        sb.append("*Model: ")
                            .append(sanitizeText(analysis.model.ifBlank { "-" }, key))
                            .append("*\n\n")
                    }
                } else {
                    sb.append("Analisis AI belum dibuat untuk temuan ini.\n\n")
                }
            }
        }

        sb.append("## Catatan\n\n")
        sb.append("- Laporan ini dibuat otomatis oleh ").append(APP_NAME).append(" memakai Nuclei.\n")
        sb.append("- Hasil scanner perlu verifikasi manual sebelum dijadikan kesimpulan akhir.\n")
        sb.append("- Pengujian hanya boleh dilakukan pada target yang dimiliki atau yang sudah mendapat izin tertulis.\n\n")

        sb.append("---\n\n")
        sb.append("Dibuat: ").append(formatTime(data.generatedAt)).append("\n\n")
        val models = aiModels(data.analyses)
        if (models.isNotBlank()) {
            sb.append("Model AI: ").append(sanitizeText(models, key)).append("\n\n")
        }
        sb.append(APP_NAME).append(" v").append(data.appVersion).append("\n")
        return sb.toString()
    }

    private fun mdRow(sb: StringBuilder, label: String, value: String) {
        sb.append("| ").append(label).append(" | ")
            .append(value.replace("|", "\\|").replace("\n", " "))
            .append(" |\n")
    }

    // ---------------------------------------------------------------- JSON

    private fun generateJson(data: ReportData): String {
        val key = data.apiKey
        val scan = data.scan
        val findings = data.findings
        val counts = severityCounts(findings)

        val root = JSONObject()
        val metadata = JSONObject()
            .put("title", REPORT_TITLE)
            .put("application", APP_NAME)
            .put("app_version", data.appVersion)
            .put("generated_at", data.generatedAt)
            .put("generated_at_iso", isoTime(data.generatedAt))
            .put("target", sanitizeText(scan.target, key))
            .put("preset", presetLabel(scan))
            .put("started_at", scan.createdAt)
            .put("started_at_iso", isoTime(scan.createdAt))
            .put("duration_ms", scan.durationMs)
            .put("executed_templates", scan.executedTemplates)
            .put("http_connections", scan.httpConnections)
            .put("status", scan.status)
            .put("template_version", scan.templateVersion)
            .put("finding_count", findings.size)
        root.put("metadata", metadata)

        val summary = JSONObject()
        SEVERITIES.forEach { sev -> summary.put(sev, counts[sev] ?: 0) }
        root.put("severity_summary", summary)

        val array = JSONArray()
        findings.forEach { finding ->
            val details = NucleiOutputParser.parseDastDetails(finding.rawJson)
            val item = JSONObject()
                .put("id", finding.id)
                .put("template_id", sanitizeText(finding.templateId, key))
                .put("template_name", sanitizeText(finding.templateName, key))
                .put("severity", finding.severity)
                .put("matched_at", sanitizeText(finding.matchedAt, key))
                .put("parameter", sanitizeText(details.parameter, key))
                .put("payload", sanitizeText(details.payload, key))
                .put("extracted", sanitizeText(finding.extracted, key))
                .put("curl_command", sanitizeText(finding.curl, key))
                .put("description", sanitizeText(finding.description, key))
                .put("reference", sanitizeText(finding.reference, key))
                .put("timestamp", finding.timestamp)
                .put("nuclei_raw", sanitizeRawJson(finding.rawJson, key))
            data.analyses[finding.id]?.let { analysis ->
                item.put(
                    "ai_analysis",
                    JSONObject()
                        .put("model", sanitizeText(analysis.model, key))
                        .put("analyzed_at", analysis.analyzedAt)
                        .put("analyzed_at_iso", isoTime(analysis.analyzedAt))
                        .put("content", sanitizeText(analysis.analysis, key))
                )
            }
            array.put(item)
        }
        root.put("findings", array)
        if (findings.isEmpty()) {
            root.put("note", zeroExplanation(scan))
        }
        return root.toString(2)
    }

    // ------------------------------------------------------------- helpers

    private fun severityCounts(findings: List<FindingEntity>): Map<String, Int> {
        return SEVERITIES.associateWith { sev ->
            findings.count { it.severity.equals(sev, ignoreCase = true) }
        }
    }

    private fun presetLabel(scan: ScanEntity): String {
        val id = scan.presetId.trim()
        if (id.isBlank()) return "-"
        return TemplatePreset.fromId(id)?.label ?: id
    }

    private fun aiModels(analyses: Map<Long, FindingAnalysisEntity>): String {
        return analyses.values
            .map { it.model.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(", ")
    }

    private fun zeroExplanation(scan: ScanEntity): String {
        return if (scan.presetId.equals("dast", ignoreCase = true)) {
            "Tidak ada template fuzzing yang cocok di target ini. Ini bukan berarti target aman, " +
                "kerentanan logika aplikasi seperti SQLi/XSS di form tetap bisa ada dan tidak terdeteksi. " +
                "Coba cek manual dengan Burp Suite/ZAP."
        } else {
            "Tidak ada template yang cocok di target ini. Ini bukan berarti target aman, " +
                "kerentanan logika aplikasi seperti SQLi/XSS di form tidak terdeteksi preset ini. " +
                "Coba preset DAST."
        }
    }

    fun formatTime(millis: Long): String {
        if (millis <= 0L) return "-"
        val sdf = SimpleDateFormat("dd MMM yyyy, HH:mm z", Locale("id", "ID"))
        return sdf.format(Date(millis))
    }

    fun isoTime(millis: Long): String {
        if (millis <= 0L) return ""
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        return sdf.format(Date(millis))
    }

    private fun formatDurationMs(ms: Long): String {
        if (ms <= 0L) return "-"
        val totalSeconds = ms / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return if (minutes > 0) "${minutes}m ${seconds}s" else "${seconds}s"
    }

    private val HTML_CSS = """
        :root { color-scheme: dark; }
        * { box-sizing: border-box; }
        body {
          margin: 0;
          background: #050806;
          color: #E6F2E9;
          font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Arial, sans-serif;
          line-height: 1.55;
          -webkit-text-size-adjust: 100%;
        }
        .wrap { max-width: 920px; margin: 0 auto; padding: 22px 14px 44px; }
        .hero { padding: 4px 2px 10px; }
        h1 { margin: 0 0 4px; font-size: 24px; line-height: 1.25; color: #39FF88; }
        h2 { margin: 0 0 10px; font-size: 17px; color: #39FF88; }
        h3 { margin: 0; font-size: 16px; color: #E6F2E9; }
        h4 { margin: 16px 0 8px; font-size: 14px; color: #39FF88; }
        h5 { margin: 14px 0 6px; font-size: 14px; color: #39FF88; }
        p { margin: 8px 0; }
        ul, ol { margin: 6px 0 8px; padding-left: 22px; }
        li { margin: 3px 0; }
        .brand { margin: 0; color: #8FA696; font-size: 13px; }
        .card {
          background: #0B130D;
          border: 1px solid #1F4D2E;
          border-radius: 14px;
          padding: 14px;
          margin: 12px 0;
        }
        table { width: 100%; border-collapse: collapse; }
        th, td {
          border: 1px solid #1F4D2E;
          padding: 7px 9px;
          text-align: left;
          vertical-align: top;
          font-size: 13px;
          word-break: break-word;
        }
        th { background: #0F1D13; color: #39FF88; font-weight: 700; }
        .kv th { width: 42%; }
        .sev-table td:last-child { width: 28%; font-weight: 700; }
        .section-title { margin: 22px 0 6px; }
        .finding-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 4px; }
        .template-id { margin: 2px 0 8px; color: #5CF2A5; font-size: 12px; }
        .label { color: #39FF88; font-weight: 700; }
        .muted { color: #8FA696; font-size: 12px; }
        .mono, code, pre {
          font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, "Courier New", monospace;
        }
        code { color: #8CFFB8; font-size: 12px; }
        pre {
          background: #060B07;
          border: 1px solid #1F4D2E;
          border-radius: 10px;
          padding: 10px;
          overflow-x: auto;
          white-space: pre-wrap;
          word-break: break-word;
          margin: 6px 0 10px;
        }
        pre code { color: #BFE8CC; font-size: 12px; line-height: 1.45; }
        .md code { background: #0F1D13; padding: 1px 4px; border-radius: 4px; }
        a { color: #5CF2A5; word-break: break-all; }
        .badge {
          display: inline-block;
          padding: 2px 9px;
          border-radius: 999px;
          font-size: 11px;
          font-weight: 800;
          letter-spacing: .3px;
          border: 1px solid #555;
          color: #ccc;
          background: rgba(255,255,255,.06);
        }
        .sev-critical { color: #FF5C5C; border-color: #FF5C5C; background: rgba(255,92,92,.14); }
        .sev-high { color: #FF9F43; border-color: #FF9F43; background: rgba(255,159,67,.14); }
        .sev-medium { color: #FFD166; border-color: #FFD166; background: rgba(255,209,102,.14); }
        .sev-low { color: #5CC8FF; border-color: #5CC8FF; background: rgba(92,200,255,.14); }
        .sev-info { color: #9FB3A6; border-color: #9FB3A6; background: rgba(159,179,166,.14); }
        .note ul { margin: 4px 0 0; }
        .footer {
          border-top: 1px solid #1F4D2E;
          margin-top: 22px;
          padding-top: 10px;
          color: #8FA696;
          font-size: 12px;
        }
        .footer p { margin: 3px 0; }
        @media print {
          :root { color-scheme: light; }
          body { background: #fff !important; color: #111 !important; }
          .wrap { max-width: none; padding: 0; }
          .card { background: #fff !important; border-color: #bbb !important; }
          h1, h2, h3, h4, h5, .label, .template-id { color: #000 !important; }
          .brand, .muted, .footer { color: #333 !important; }
          th { background: #eee !important; color: #111 !important; }
          th, td { border-color: #999 !important; }
          pre { background: #f4f4f4 !important; border-color: #bbb !important; }
          pre code, code { color: #111 !important; background: #eee !important; }
          a { color: #000 !important; }
          .badge {
            color: #000 !important;
            background: #eee !important;
            border-color: #555 !important;
          }
        }
    """.trimIndent()
}
