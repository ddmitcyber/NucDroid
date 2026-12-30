package com.nucdroid.app.report

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.nucdroid.app.BuildConfig
import com.nucdroid.app.NucDroidApp
import com.nucdroid.app.data.local.FindingAnalysisEntity
import com.nucdroid.app.data.local.FindingEntity
import com.nucdroid.app.data.local.ScanEntity
import org.json.JSONObject
import java.io.File

data class SavedReport(
    val fileName: String,
    val cacheFile: File,
    val mimeType: String
)

/**
 * Menyiapkan data laporan dari Room, menulis ke lokasi pilihan pengguna lewat
 * URI SAF, dan menyiapkan salinan cache untuk dibagikan via FileProvider.
 */
object ReportExporter {

    fun buildData(
        context: Context,
        scan: ScanEntity,
        findings: List<FindingEntity>,
        analyses: List<FindingAnalysisEntity>,
        generatedAt: Long = System.currentTimeMillis()
    ): ReportData {
        val app = context.applicationContext as NucDroidApp
        val ai = app.container.settingsStore.settings.value.ai
        return ReportData(
            scan = scan,
            findings = findings,
            analyses = analyses.associateBy { it.findingId },
            generatedAt = generatedAt,
            appVersion = BuildConfig.VERSION_NAME,
            apiKey = ai.apiKey
        )
    }

    /**
     * Konten laporan dibuat, diverifikasi keamanannya, dan dicek formatnya
     * SEBELUM file ditulis. Fungsi ini hanya untuk laporan scan; teks detail
     * satu temuan (ExportUtils.findingDetailText) tidak pernah lewat sini.
     */
    fun generateContent(data: ReportData, format: ReportFormat): String {
        val content = ReportGenerator.generate(data, format)
        validateContent(content, format)
        return content
    }

    fun previewHtml(data: ReportData): String =
        generateContent(data, ReportFormat.HTML)

    fun validateContent(content: String, format: ReportFormat) {
        when (format) {
            ReportFormat.HTML -> {
                if (!content.startsWith("<!DOCTYPE html>") || !content.contains("</html>")) {
                    throw IllegalStateException(
                        "Konten laporan HTML tidak valid (harus diawali <!DOCTYPE html>)."
                    )
                }
            }
            ReportFormat.MARKDOWN -> {
                if (!content.startsWith("# ")) {
                    throw IllegalStateException("Konten laporan Markdown tidak valid.")
                }
            }
            ReportFormat.JSON -> {
                runCatching { JSONObject(content) }.getOrElse {
                    throw IllegalStateException("Konten laporan JSON tidak valid.")
                }
            }
        }
    }

    fun writeToUri(context: Context, uri: Uri, content: String) {
        val output = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IllegalStateException("Tidak bisa membuka lokasi tujuan.")
        output.use { stream ->
            stream.write(content.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
    }

    fun writeCacheCopy(context: Context, fileName: String, content: String): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, fileName)
        file.writeText(content, Charsets.UTF_8)
        return file
    }

    fun shareSaved(context: Context, saved: SavedReport) {
        val uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            saved.cacheFile
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            // Type mengikuti format laporan: text/html, text/markdown, atau
            // application/json. Jangan pernah text/plain untuk semua format.
            type = saved.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "NucDroid — Laporan Pemindaian Keamanan")
            putExtra(Intent.EXTRA_TITLE, saved.fileName)
            clipData = ClipData.newRawUri(saved.fileName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Bagikan laporan")
        if (context !is Activity) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
