package com.nucdroid.app.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.nucdroid.app.data.local.FindingEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ExportUtils {

    /**
     * Teks polos satu temuan untuk tombol COPY / SHARE DETAIL di dialog detail.
     * BUKAN laporan scan — laporan scan dibuat ReportGenerator/ReportExporter.
     */
    fun findingDetailText(finding: FindingEntity): String {
        return buildString {
            appendLine("Template : ${finding.templateName} (${finding.templateId})")
            appendLine("Severity : ${finding.severity.uppercase()}")
            appendLine("Matched  : ${finding.matchedAt}")
            if (finding.extracted.isNotBlank()) appendLine("Extracted: ${finding.extracted}")
            if (finding.description.isNotBlank()) appendLine("Deskripsi: ${finding.description}")
            if (finding.reference.isNotBlank()) appendLine("Referensi: ${finding.reference}")
            if (finding.curl.isNotBlank()) appendLine("Curl     : ${finding.curl}")
            appendLine("Waktu    : ${finding.timestamp}")
        }.trim()
    }

    /** Bagikan teks detail satu temuan saja (bukan file laporan). */
    fun shareFindingDetailText(context: Context, title: String, text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startChooser(context, intent, title)
    }

    fun exportFindings(context: Context, findings: List<FindingEntity>): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(dir, "nucdroid-results-$stamp.jsonl")
        file.bufferedWriter(Charsets.UTF_8).use { writer ->
            findings.forEach { finding ->
                val line = finding.rawJson.ifBlank { findingToJson(finding) }
                writer.write(line.replace("\n", " "))
                writer.newLine()
            }
        }
        return file
    }

    fun shareFile(context: Context, file: File, mimeType: String = "application/json") {
        val uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "NucDroid Results")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startChooser(context, intent, "Export NucDroid Results")
    }

    private fun startChooser(context: Context, intent: Intent, title: String) {
        val chooser = Intent.createChooser(intent, title)
        if (context !is Activity) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun findingToJson(finding: FindingEntity): String {
        val info = JSONObject()
            .put("name", finding.templateName)
            .put("severity", finding.severity)
            .put("description", finding.description)
        if (finding.reference.isNotBlank()) {
            info.put("reference", JSONArray(finding.reference.lines()))
        }
        return JSONObject()
            .put("template-id", finding.templateId)
            .put("info", info)
            .put("matched-at", finding.matchedAt)
            .put("extracted-results", JSONArray(finding.extracted.lines().filter { it.isNotBlank() }))
            .put("curl-command", finding.curl)
            .put("timestamp", finding.timestamp)
            .toString()
    }
}
