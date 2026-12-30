package com.nucdroid.app.ui.components

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nucdroid.app.data.local.ScanEntity
import com.nucdroid.app.report.ReportData
import com.nucdroid.app.report.ReportExporter
import com.nucdroid.app.report.ReportFormat
import com.nucdroid.app.report.ReportGenerator
import com.nucdroid.app.report.SavedReport
import com.nucdroid.app.ui.theme.BorderGreen
import com.nucdroid.app.ui.theme.NeonGreen
import com.nucdroid.app.ui.theme.SurfaceVariantDark
import com.nucdroid.app.ui.theme.TextMuted
import com.nucdroid.app.ui.theme.TextPrimary
import com.nucdroid.app.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReportSaver internal constructor(
    private val start: (ReportFormat, ReportData) -> Unit
) {
    fun save(format: ReportFormat, data: ReportData) = start(format, data)
}

private data class PendingReport(val format: ReportFormat, val data: ReportData)

/**
 * Membuat launcher SAF CreateDocument untuk ketiga format laporan. Konten
 * dibuat dan diverifikasi dulu sebelum ditulis ke URI pilihan pengguna, lalu
 * salinan cache disiapkan untuk dibagikan lewat FileProvider.
 */
@Composable
fun rememberReportSaver(
    onSaved: (SavedReport) -> Unit,
    onError: (String) -> Unit
): ReportSaver {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<PendingReport?>(null) }

    fun handleResult(uri: Uri?, format: ReportFormat) {
        val request = pending
        pending = null
        if (uri == null || request == null || request.format != format) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val content = ReportExporter.generateContent(request.data, format)
                    val fileName = ReportGenerator.defaultFileName(
                        request.data.scan,
                        format,
                        request.data.generatedAt
                    )
                    ReportExporter.writeToUri(context, uri, content)
                    val cache = ReportExporter.writeCacheCopy(context, fileName, content)
                    SavedReport(fileName, cache, format.mimeType)
                }
            }
            result.fold(
                onSuccess = { saved ->
                    Toast.makeText(context, "Laporan tersimpan: ${saved.fileName}", Toast.LENGTH_LONG).show()
                    onSaved(saved)
                },
                onFailure = { error ->
                    val message = error.message ?: error.javaClass.simpleName
                    Toast.makeText(context, "Gagal menyimpan laporan: $message", Toast.LENGTH_LONG).show()
                    onError(message)
                }
            )
        }
    }

    val htmlLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ReportFormat.HTML.mimeType)
    ) { uri -> handleResult(uri, ReportFormat.HTML) }
    val markdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ReportFormat.MARKDOWN.mimeType)
    ) { uri -> handleResult(uri, ReportFormat.MARKDOWN) }
    val jsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ReportFormat.JSON.mimeType)
    ) { uri -> handleResult(uri, ReportFormat.JSON) }

    return remember {
        ReportSaver { format, data ->
            pending = PendingReport(format, data)
            val fileName = ReportGenerator.defaultFileName(data.scan, format, data.generatedAt)
            when (format) {
                ReportFormat.HTML -> htmlLauncher.launch(fileName)
                ReportFormat.MARKDOWN -> markdownLauncher.launch(fileName)
                ReportFormat.JSON -> jsonLauncher.launch(fileName)
            }
        }
    }
}

@Composable
fun ReportFormatDialog(
    scan: ScanEntity,
    onDismiss: () -> Unit,
    onSelect: (ReportFormat) -> Unit,
    onPreview: () -> Unit = {}
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            shape = RoundedCornerShape(20.dp),
            color = SurfaceVariantDark,
            border = BorderStroke(1.dp, BorderGreen)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Description,
                        contentDescription = null,
                        tint = NeonGreen
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Export Laporan",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Pilih format laporan untuk ${scan.target}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(14.dp))
                NeonButton(
                    text = "Pratinjau Laporan",
                    onClick = onPreview,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Default.Visibility
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Pilih format untuk disimpan:",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormatOption(
                        title = "HTML",
                        subtitle = "Laporan mandiri, rapi dibuka di browser HP",
                        onClick = { onSelect(ReportFormat.HTML) }
                    )
                    FormatOption(
                        title = "Markdown",
                        subtitle = "Teks terstruktur untuk catatan atau dokumentasi",
                        onClick = { onSelect(ReportFormat.MARKDOWN) }
                    )
                    FormatOption(
                        title = "JSON",
                        subtitle = "Data terstruktur dengan semua field temuan",
                        onClick = { onSelect(ReportFormat.JSON) }
                    )
                }
                Spacer(Modifier.height(12.dp))
                NeonOutlineButton(
                    text = "Batal",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun FormatOption(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = SurfaceVariantDark,
        border = BorderStroke(1.dp, BorderGreen),
        onClick = onClick
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = NeonGreen
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
        }
    }
}

@Composable
fun SavedReportDialog(
    saved: SavedReport,
    onShare: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            shape = RoundedCornerShape(20.dp),
            color = SurfaceVariantDark,
            border = BorderStroke(1.dp, BorderGreen)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = NeonGreen
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Laporan tersimpan",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = saved.fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeonButton(
                        text = "Bagikan",
                        onClick = onShare,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.Share
                    )
                    NeonOutlineButton(
                        text = "Tutup",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}


/**
 * Menampilkan HTML laporan yang baru di-generate di WebView dalam aplikasi.
 * JavaScript dimatikan total, tidak ada akses file/konten lokal, dan navigasi
 * keluar dari laporan diblokir.
 */
@Composable
fun ReportPreviewDialog(
    html: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val webView = remember {
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.parseColor("#050806"))
            settings.javaScriptEnabled = false
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.loadsImagesAutomatically = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = true
            }
        }
    }
    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }
    LaunchedEffect(html) {
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp)
                .fillMaxHeight(0.95f),
            shape = RoundedCornerShape(20.dp),
            color = SurfaceVariantDark,
            border = BorderStroke(1.dp, BorderGreen)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = null,
                        tint = NeonGreen
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Pratinjau Laporan",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary
                        )
                        Text(
                            text = "HTML • JavaScript dimatikan",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Tutup pratinjau",
                            tint = TextSecondary
                        )
                    }
                }
                HorizontalDivider(color = BorderGreen)
                AndroidView(
                    factory = { webView },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            }
        }
    }
}
