package com.nucdroid.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.widget.Toast
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nucdroid.app.data.local.ScanEntity
import com.nucdroid.app.report.ReportExporter
import com.nucdroid.app.report.ReportFormat
import com.nucdroid.app.report.SavedReport
import com.nucdroid.app.ui.components.EmptyState
import com.nucdroid.app.ui.components.NeonCard
import com.nucdroid.app.ui.components.NeonOutlineButton
import com.nucdroid.app.ui.components.ReportFormatDialog
import com.nucdroid.app.ui.components.ReportPreviewDialog
import com.nucdroid.app.ui.components.SavedReportDialog
import com.nucdroid.app.ui.components.ScreenHeader
import com.nucdroid.app.ui.components.StatusBadge
import com.nucdroid.app.ui.components.rememberReportSaver
import com.nucdroid.app.ui.formatTimestamp
import com.nucdroid.app.ui.theme.BorderGreen
import com.nucdroid.app.ui.theme.CriticalRed
import com.nucdroid.app.ui.theme.HighOrange
import com.nucdroid.app.ui.theme.NeonGreen
import com.nucdroid.app.ui.theme.SurfaceDark
import com.nucdroid.app.ui.theme.SurfaceVariantDark
import com.nucdroid.app.ui.theme.TextMuted
import com.nucdroid.app.ui.theme.TextPrimary
import com.nucdroid.app.ui.theme.TextSecondary
import com.nucdroid.app.viewmodel.HistoryViewModel
import com.nucdroid.app.viewmodel.NucDroidViewModelFactory

@Composable
fun HistoryScreen(
    factory: NucDroidViewModelFactory,
    onRescanReady: () -> Unit,
    onOpenResults: () -> Unit
) {
    val viewModel: HistoryViewModel = viewModel(factory = factory)
    val scans by viewModel.scans.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<ScanEntity?>(null) }
    var reportScan by remember { mutableStateOf<ScanEntity?>(null) }
    var savedReport by remember { mutableStateOf<SavedReport?>(null) }
    var previewHtml by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val reportSaver = rememberReportSaver(
        onSaved = { savedReport = it },
        onError = { }
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            ScreenHeader(
                title = "History",
                subtitle = "Riwayat pemindaian tersimpan lokal di Room"
            )
        }
        item {
            Text(
                text = "${scans.size} riwayat scan",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
        }

        if (scans.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.DateRange,
                    title = "Belum ada riwayat",
                    subtitle = "Setiap scan yang selesai, dihentikan, atau gagal akan tercatat di sini."
                )
            }
        } else {
            items(items = scans, key = { it.id }) { scan ->
                HistoryCard(
                    scan = scan,
                    onOpen = {
                        viewModel.openResults(scan.id) { onOpenResults() }
                    },
                    onRescan = {
                        viewModel.rescan(scan) { onRescanReady() }
                    },
                    onDelete = { pendingDelete = scan },
                    onExport = { reportScan = scan },
                    onPreview = {
                        viewModel.loadReportData(
                            scan = scan,
                            onLoaded = { data -> previewHtml = ReportExporter.previewHtml(data) },
                            onError = { message ->
                                Toast.makeText(
                                    context,
                                    "Gagal membuat pratinjau: $message",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        )
                    }
                )
            }
        }
    }

    reportScan?.let { scan ->
        ReportFormatDialog(
            scan = scan,
            onDismiss = { reportScan = null },
            onSelect = { format ->
                reportScan = null
                viewModel.loadReportData(
                    scan = scan,
                    onLoaded = { data -> reportSaver.save(format, data) },
                    onError = { message ->
                        Toast.makeText(context, "Gagal memuat laporan: $message", Toast.LENGTH_LONG).show()
                    }
                )
            },
            onPreview = {
                reportScan = null
                viewModel.loadReportData(
                    scan = scan,
                    onLoaded = { data -> previewHtml = ReportExporter.previewHtml(data) },
                    onError = { message ->
                        Toast.makeText(
                            context,
                            "Gagal membuat pratinjau: $message",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                )
            }
        )
    }

    previewHtml?.let { html ->
        ReportPreviewDialog(
            html = html,
            onDismiss = { previewHtml = null }
        )
    }

    savedReport?.let { saved ->
        SavedReportDialog(
            saved = saved,
            onShare = { ReportExporter.shareSaved(context, saved) },
            onDismiss = { savedReport = null }
        )
    }

    pendingDelete?.let { scan ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = SurfaceVariantDark,
            shape = RoundedCornerShape(20.dp),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = CriticalRed,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Hapus Riwayat", color = TextPrimary)
                }
            },
            text = {
                Text(
                    text = "Hapus riwayat scan ${scan.target}? Semua temuan yang terkait dengan scan ini juga akan dihapus dari database.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteScan(scan.id)
                        pendingDelete = null
                    }
                ) {
                    Text("HAPUS", color = CriticalRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Batal", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun HistoryCard(
    scan: ScanEntity,
    onOpen: () -> Unit,
    onRescan: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    onPreview: () -> Unit
) {
    val statusColor = when (scan.status.uppercase()) {
        "COMPLETED" -> NeonGreen
        "WARNING" -> HighOrange
        "STOPPED", "CANCELLED" -> HighOrange
        "FAILED" -> CriticalRed
        else -> TextMuted
    }
    NeonCard(modifier = Modifier.clickable(onClick = onOpen)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = scan.target,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = formatTimestamp(scan.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
            }
            Spacer(Modifier.width(8.dp))
            StatusBadge(text = scan.status, color = statusColor, showDot = false)
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = "Prompt",
            style = MaterialTheme.typography.labelSmall,
            color = NeonGreen,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = scan.prompt.ifBlank { "-" },
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(8.dp))
        Text(
            text = scan.command,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(SurfaceDark)
                .border(1.dp, BorderGreen, RoundedCornerShape(10.dp))
                .padding(10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = NeonGreen,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusBadge(
                text = "${scan.findingCount} temuan",
                color = if (scan.findingCount > 0) NeonGreen else TextMuted,
                showDot = false
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Hapus riwayat",
                    tint = CriticalRed,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeonOutlineButton(
                text = "LIHAT HASIL",
                onClick = onOpen,
                modifier = Modifier.weight(1f)
            )
            NeonOutlineButton(
                text = "SCAN ULANG",
                onClick = onRescan,
                modifier = Modifier.weight(1f),
                icon = Icons.Default.Refresh
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NeonOutlineButton(
                text = "EXPORT LAPORAN",
                onClick = onExport,
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Default.Description
            )
            NeonOutlineButton(
                text = "PRATINJAU LAPORAN",
                onClick = onPreview,
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Default.Visibility
            )
        }
    }
}
