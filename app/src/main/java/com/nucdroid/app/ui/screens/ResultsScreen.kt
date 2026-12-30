package com.nucdroid.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nucdroid.app.ai.FindingAnalysisPrompt
import com.nucdroid.app.data.ExportUtils
import com.nucdroid.app.data.local.FindingAnalysisEntity
import com.nucdroid.app.data.local.FindingEntity
import com.nucdroid.app.data.local.ScanEntity
import com.nucdroid.app.nuclei.NucleiOutputParser
import com.nucdroid.app.report.ReportExporter
import com.nucdroid.app.report.ReportFormat
import com.nucdroid.app.report.SavedReport
import com.nucdroid.app.ui.components.AnalysisMarkdown
import com.nucdroid.app.ui.components.EmptyState
import com.nucdroid.app.ui.components.MessageBanner
import com.nucdroid.app.ui.components.NeonButton
import com.nucdroid.app.ui.components.NeonCard
import com.nucdroid.app.ui.components.NeonOutlineButton
import com.nucdroid.app.ui.components.ReportFormatDialog
import com.nucdroid.app.ui.components.ReportPreviewDialog
import com.nucdroid.app.ui.components.SavedReportDialog
import com.nucdroid.app.ui.components.ScreenHeader
import com.nucdroid.app.ui.components.SeverityBadge
import com.nucdroid.app.ui.components.SmallActionChip
import com.nucdroid.app.ui.components.rememberReportSaver
import com.nucdroid.app.ui.components.StatusBadge
import com.nucdroid.app.ui.components.neonTextFieldColors
import com.nucdroid.app.ui.formatFindingTimestamp
import com.nucdroid.app.ui.formatTimestamp
import com.nucdroid.app.ui.theme.BorderGreen
import com.nucdroid.app.ui.theme.CriticalRed
import com.nucdroid.app.ui.theme.NeonGreen
import com.nucdroid.app.ui.theme.NeonTeal
import com.nucdroid.app.ui.theme.SurfaceDark
import com.nucdroid.app.ui.theme.SurfaceVariantDark
import com.nucdroid.app.ui.theme.TextMuted
import com.nucdroid.app.ui.theme.TextPrimary
import com.nucdroid.app.ui.theme.TextSecondary
import com.nucdroid.app.viewmodel.BatchAiState
import com.nucdroid.app.viewmodel.FindingAnalysisRun
import com.nucdroid.app.viewmodel.FindingGroup
import com.nucdroid.app.viewmodel.NucDroidViewModelFactory
import com.nucdroid.app.viewmodel.ResultsViewModel
import com.nucdroid.app.viewmodel.matcherLabel

private val SEVERITY_FILTERS = listOf(
    null to "Semua",
    "critical" to "Critical",
    "high" to "High",
    "medium" to "Medium",
    "low" to "Low",
    "info" to "Info"
)

@Composable
fun ResultsScreen(
    factory: NucDroidViewModelFactory,
    onOpenSettings: () -> Unit = {}
) {
    val viewModel: ResultsViewModel = viewModel(factory = factory)
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var expanded by remember { mutableStateOf(setOf<String>()) }
    val latestScanId = remember(ui.scans) {
        (ui.scans.maxByOrNull { it.createdAt } ?: ui.scans.maxByOrNull { it.id })?.id
    }
    val isLatestSession = !ui.showingAll && latestScanId != null && ui.activeScan?.id == latestScanId
    var reportScan by remember { mutableStateOf<ScanEntity?>(null) }
    var savedReport by remember { mutableStateOf<SavedReport?>(null) }
    var previewHtml by remember { mutableStateOf<String?>(null) }
    val reportSaver = rememberReportSaver(
        onSaved = { savedReport = it },
        onError = { }
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 10.dp,
            bottom = 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            ScreenHeader(
                title = "Results",
                subtitle = "Temuan Nuclei yang diparse dari JSONL dan disimpan di Room"
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NeonOutlineButton(
                    text = "EXPORT",
                    onClick = {
                        runCatching {
                            val file = ExportUtils.exportFindings(context, ui.filtered)
                            ExportUtils.shareFile(context, file)
                            Toast.makeText(context, "Export: ${file.name}", Toast.LENGTH_SHORT).show()
                        }.onFailure { error ->
                            Toast.makeText(
                                context,
                                "Export gagal: ${error.message}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = ui.filtered.isNotEmpty(),
                    icon = Icons.Default.Download
                )
                if (isLatestSession) {
                    NeonOutlineButton(
                        text = if (ui.batchState.isRunning) {
                            "Menganalisis ${ui.batchState.current} dari ${ui.batchState.total}..."
                        } else {
                            "Analisis Semua dengan AI"
                        },
                        onClick = viewModel::analyzeAllWithAi,
                        modifier = Modifier.weight(1f),
                        enabled = ui.all.isNotEmpty() &&
                            !ui.batchState.isRunning &&
                            !ui.analysisRun.isAnalyzing,
                        loading = ui.batchState.isRunning,
                        icon = Icons.Default.AutoAwesome
                    )
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NeonOutlineButton(
                    text = "EXPORT LAPORAN",
                    onClick = { ui.activeScan?.let { reportScan = it } },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = ui.activeScan != null,
                    icon = Icons.Default.Description
                )
                NeonOutlineButton(
                    text = "PRATINJAU LAPORAN",
                    onClick = {
                        ui.activeScan?.let { scan ->
                            viewModel.loadReportData(
                                scan = scan,
                                onLoaded = { data ->
                                    previewHtml = ReportExporter.previewHtml(data)
                                },
                                onError = { message ->
                                    Toast.makeText(
                                        context,
                                        "Gagal membuat pratinjau: $message",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = ui.activeScan != null,
                    icon = Icons.Default.Visibility
                )
            }
        }

        if (ui.batchState.isRunning || ui.batchState.message != null) {
            item {
                BatchProgressCard(
                    batch = ui.batchState,
                    onCancel = viewModel::cancelAiWork
                )
            }
        }

        // Filter sesi scan: default sesi terakhir, bisa semua atau sesi tertentu.
        item {
            NeonCard(background = SurfaceDark, padding = 12.dp) {
                Text(
                    text = "SESI SCAN",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonGreen,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                val scopeLabel = when {
                    ui.showingAll -> "Semua temuan dari ${ui.scans.size} sesi"
                    ui.activeScan != null ->
                        "${ui.activeScan!!.target} • ${formatTimestamp(ui.activeScan!!.createdAt)}"
                    else -> "Belum ada sesi scan"
                }
                Text(
                    text = scopeLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmallActionChip(
                        text = "Terakhir",
                        selected = ui.filter == null,
                        onClick = { viewModel.showLatest() }
                    )
                    SmallActionChip(
                        text = "Semua (${ui.overallCount})",
                        selected = ui.showingAll,
                        onClick = { viewModel.showAll() }
                    )
                    ui.scans.take(8).forEach { scan ->
                        val selected = !ui.showingAll && ui.activeScan?.id == scan.id
                        SmallActionChip(
                            text = "${scan.target.take(22)} • ${formatTimestamp(scan.createdAt)}",
                            selected = selected,
                            onClick = { viewModel.showScan(scan.id) }
                        )
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = ui.query,
                onValueChange = viewModel::setQuery,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Cari template, matched-at, atau extracted...", color = TextMuted) },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, tint = TextSecondary)
                },
                trailingIcon = {
                    if (ui.query.isNotBlank()) {
                        IconButton(onClick = { viewModel.setQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Hapus pencarian", tint = TextSecondary)
                        }
                    }
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
                shape = RoundedCornerShape(12.dp),
                colors = neonTextFieldColors()
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SEVERITY_FILTERS.forEach { (value, label) ->
                    val count = if (value == null) {
                        ui.queryMatchedCount
                    } else {
                        ui.severityCounts[value] ?: 0
                    }
                    SmallActionChip(
                        text = "$label ($count)",
                        selected = ui.severity == value,
                        dimmed = count == 0,
                        onClick = { viewModel.setSeverity(value) }
                    )
                }
            }
        }

        item {
            Text(
                text = ui.summary,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                fontWeight = FontWeight.Bold
            )
        }

        if (ui.groups.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.Search,
                    title = if (ui.all.isEmpty()) "Belum ada temuan" else "Tidak ada temuan yang cocok",
                    subtitle = when {
                        ui.all.isEmpty() && ui.overallCount > 0 ->
                            "Sesi ini tidak punya temuan. Pilih 'Semua' atau sesi lain di atas."
                        ui.all.isEmpty() ->
                            "Jalankan scan dari Home. Temuan akan otomatis muncul di sini setelah scan selesai."
                        else ->
                            "Ubah filter severity atau kata pencarian untuk melihat temuan lain."
                    }
                )
            }
        } else {
            items(items = ui.groups, key = { it.key }) { group ->
                val isExpanded = group.key in expanded
                val representative = group.findings.firstOrNull { ui.analyses.containsKey(it.id) }
                    ?: group.findings.firstOrNull()
                val hasAnalysis = group.findings.any { ui.analyses.containsKey(it.id) }
                val groupRun = representative?.let { finding ->
                    ui.analysisRun.takeIf { it.findingId == finding.id }
                }
                FindingGroupCard(
                    group = group,
                    expanded = isExpanded,
                    hasAnalysis = hasAnalysis,
                    aiRunning = groupRun?.isAnalyzing == true,
                    aiPhase = groupRun?.phase.orEmpty().ifBlank { "Membaca temuan..." },
                    onToggle = {
                        expanded = if (isExpanded) expanded - group.key else expanded + group.key
                    },
                    onFindingClick = { viewModel.selectFinding(it) },
                    onExplain = {
                        representative?.let { viewModel.explainFinding(it) }
                    },
                    onCancel = viewModel::cancelAiWork
                )
            }
        }
    }

    ui.selected?.let { finding ->
        val findingAnalysis = ui.analyses[finding.id]
        val findingRun = ui.analysisRun.takeIf { it.findingId == finding.id }
        FindingDetailDialog(
            finding = finding,
            analysis = findingAnalysis,
            run = findingRun,
            onDismiss = { viewModel.selectFinding(null) },
            onCopy = {
                clipboard.setText(AnnotatedString(ExportUtils.findingDetailText(finding)))
                Toast.makeText(context, "Detail temuan disalin.", Toast.LENGTH_SHORT).show()
            },
            onShare = {
                ExportUtils.shareFindingDetailText(
                    context,
                    "NucDroid: ${finding.templateName}",
                    ExportUtils.findingDetailText(finding)
                )
            },
            onCopyPrompt = {
                clipboard.setText(AnnotatedString(FindingAnalysisPrompt.buildFullPrompt(finding)))
                Toast.makeText(context, "Prompt tersalin", Toast.LENGTH_SHORT).show()
            },
            onExplain = { viewModel.explainFinding(finding) },
            onReanalyze = { viewModel.reanalyzeFinding(finding) },
            onCancelAnalysis = viewModel::cancelAiWork,
            onCopyAnalysis = {
                if (findingAnalysis != null) {
                    clipboard.setText(AnnotatedString(findingAnalysis.analysis))
                    Toast.makeText(context, "Analisis disalin.", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    ui.noApiKeyFinding?.let { finding ->
        NoApiKeyDialog(
            finding = finding,
            onDismiss = viewModel::dismissNoApiKey,
            onOpenSettings = {
                viewModel.dismissNoApiKey()
                viewModel.selectFinding(null)
                onOpenSettings()
            },
            onCopyPrompt = {
                clipboard.setText(AnnotatedString(FindingAnalysisPrompt.buildFullPrompt(finding)))
                Toast.makeText(context, "Prompt tersalin", Toast.LENGTH_SHORT).show()
                viewModel.dismissNoApiKey()
            }
        )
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
                        Toast.makeText(
                            context,
                            "Gagal memuat laporan: $message",
                            Toast.LENGTH_LONG
                        ).show()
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
}

@Composable
private fun FindingGroupCard(
    group: FindingGroup,
    expanded: Boolean,
    hasAnalysis: Boolean,
    aiRunning: Boolean,
    aiPhase: String,
    onToggle: () -> Unit,
    onFindingClick: (FindingEntity) -> Unit,
    onExplain: () -> Unit,
    onCancel: () -> Unit
) {
    val firstDetails = remember(group.findings.firstOrNull()?.rawJson) {
        NucleiOutputParser.parseDastDetails(group.findings.firstOrNull()?.rawJson.orEmpty())
    }
    NeonCard(modifier = Modifier.clickable(onClick = onToggle)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SeverityBadge(group.severity)
            Spacer(Modifier.width(8.dp))
            Text(
                text = group.templateName,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (group.findings.size > 1) {
                Spacer(Modifier.width(6.dp))
                StatusBadge(
                    text = "${group.findings.size} matcher",
                    color = NeonTeal,
                    showDot = false
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = group.templateId,
            style = MaterialTheme.typography.bodySmall,
            color = NeonGreen,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = group.matchedAt,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (!expanded && firstDetails.hasData) {
            Spacer(Modifier.height(4.dp))
            if (firstDetails.parameter.isNotBlank()) {
                Text(
                    text = "Parameter: ${firstDetails.parameter}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            if (firstDetails.payload.isNotBlank()) {
                Text(
                    text = "Payload:",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                    fontWeight = FontWeight.Bold
                )
                CopyablePayload(firstDetails.payload)
            }
        }

        if (!expanded) {
            if (group.matchers.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = group.matchers.joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = BorderGreen)
            Spacer(Modifier.height(6.dp))
            group.findings.forEach { finding ->
                val label = matcherLabel(finding).ifBlank { "-" }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onFindingClick(finding) }
                        .padding(vertical = 5.dp)
                ) {
                    Text(
                        text = "• $label",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                    val details = remember(finding.rawJson) {
                        NucleiOutputParser.parseDastDetails(finding.rawJson)
                    }
                    if (details.isFuzzing) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "MATCHED AT",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonGreen,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = finding.matchedAt,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = TextSecondary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        )
                        if (details.parameter.isNotBlank()) {
                            Text(
                                text = "Parameter: ${details.parameter}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                        if (details.payload.isNotBlank()) {
                            Text(
                                text = "PAYLOAD (tekan lama untuk menyalin)",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonGreen,
                                fontWeight = FontWeight.Bold
                            )
                            CopyablePayload(details.payload)
                        }
                    }
                    val extracted = finding.extracted
                        .lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("matcher:", ignoreCase = true) }
                        .joinToString(" | ")
                    if (extracted.isNotBlank()) {
                        Text(
                            text = extracted.take(200),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }
                    if (finding.timestamp.isNotBlank()) {
                        Text(
                            text = formatFindingTimestamp(finding.timestamp),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatFindingTimestamp(group.timestamp),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
            if (group.findings.size > 1) {
                Text(
                    text = if (expanded) "Sembunyikan matcher" else "Lihat ${group.findings.size} matcher",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonTeal,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NeonOutlineButton(
                text = when {
                    aiRunning -> aiPhase
                    hasAnalysis -> "Lihat Analisis AI"
                    else -> "Jelaskan dengan AI"
                },
                onClick = onExplain,
                modifier = Modifier.weight(1f),
                enabled = !aiRunning,
                loading = aiRunning,
                icon = Icons.Default.AutoAwesome
            )
            if (aiRunning) {
                NeonOutlineButton(
                    text = "Batal",
                    onClick = onCancel,
                    tint = CriticalRed
                )
            }
        }
    }
}

@Composable
private fun FindingDetailDialog(
    finding: FindingEntity,
    analysis: FindingAnalysisEntity?,
    run: FindingAnalysisRun?,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onCopyPrompt: () -> Unit,
    onExplain: () -> Unit,
    onReanalyze: () -> Unit,
    onCancelAnalysis: () -> Unit,
    onCopyAnalysis: () -> Unit
) {
    val scrollState = rememberScrollState()
    val isRunning = run?.isAnalyzing == true
    val analysisError = run?.takeIf { !it.isAnalyzing }?.error
    val phaseText = run?.phase.orEmpty().ifBlank { "Membaca temuan..." }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .fillMaxHeight(0.94f),
            shape = RoundedCornerShape(20.dp),
            color = SurfaceVariantDark,
            border = BorderStroke(1.dp, BorderGreen)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = finding.templateName,
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = finding.templateId,
                            style = MaterialTheme.typography.bodySmall,
                            color = NeonGreen,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup", tint = TextSecondary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SeverityBadge(finding.severity)
                    Spacer(Modifier.width(8.dp))
                    if (finding.timestamp.isNotBlank()) {
                        Text(
                            text = formatFindingTimestamp(finding.timestamp),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = BorderGreen)
                Spacer(Modifier.height(10.dp))

                val details = remember(finding.rawJson) {
                    NucleiOutputParser.parseDastDetails(finding.rawJson)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState)
                ) {
                    if (isRunning || analysis != null || analysisError != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = NeonGreen,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "ANALISIS AI",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonGreen,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        if (isRunning) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = NeonGreen,
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = phaseText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = NeonGreen,
                                trackColor = BorderGreen
                            )
                            Spacer(Modifier.height(10.dp))
                            NeonOutlineButton(
                                text = "Batalkan Analisis",
                                onClick = onCancelAnalysis,
                                modifier = Modifier.fillMaxWidth(),
                                tint = CriticalRed
                            )
                        } else if (analysis != null) {
                            Text(
                                text = "Model: ${analysis.model} • ${formatTimestamp(analysis.analyzedAt)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                            Spacer(Modifier.height(8.dp))
                            AnalysisMarkdown(markdown = analysis.analysis)
                            Spacer(Modifier.height(10.dp))
                            NeonOutlineButton(
                                text = "Copy Analisis",
                                onClick = onCopyAnalysis,
                                modifier = Modifier.fillMaxWidth(),
                                icon = Icons.Default.ContentCopy
                            )
                        } else if (analysisError != null) {
                            Text(
                                text = analysisError,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFFFB4AB)
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider(color = BorderGreen)
                        Spacer(Modifier.height(10.dp))
                    }

                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            DetailField("Matched At", finding.matchedAt)
                            if (details.parameter.isNotBlank()) {
                                DetailField("Parameter Disuntik", details.parameter)
                            }
                            if (details.method.isNotBlank()) {
                                DetailField("Metode", details.method)
                            }
                            if (finding.extracted.isNotBlank()) {
                                DetailField("Extracted", finding.extracted)
                            }
                            if (finding.description.isNotBlank()) {
                                DetailField("Deskripsi", finding.description)
                            }
                            if (finding.reference.isNotBlank()) {
                                DetailField("Referensi", finding.reference)
                            }
                        }
                    }
                    if (details.payload.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "PAYLOAD (tekan lama untuk menyalin)",
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonGreen,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(2.dp))
                        CopyablePayload(details.payload)
                    }
                    Spacer(Modifier.height(10.dp))
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (finding.curl.isNotBlank()) {
                                DetailField("Curl Command", finding.curl, monospace = true)
                            }
                            DetailField("Raw JSON", finding.rawJson, monospace = true)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeonOutlineButton(
                        text = "COPY",
                        onClick = onCopy,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.ContentCopy
                    )
                    NeonOutlineButton(
                        text = "SHARE DETAIL",
                        onClick = onShare,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.Share
                    )
                }
                Spacer(Modifier.height(8.dp))
                NeonOutlineButton(
                    text = "Copy Prompt AI",
                    onClick = onCopyPrompt,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Default.ContentCopy
                )
                Spacer(Modifier.height(8.dp))
                when {
                    isRunning -> NeonButton(
                        text = phaseText,
                        onClick = {},
                        modifier = Modifier.fillMaxWidth(),
                        loading = true,
                        icon = Icons.Default.AutoAwesome
                    )
                    analysis != null -> NeonButton(
                        text = "Analisis Ulang",
                        onClick = onReanalyze,
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Default.AutoAwesome
                    )
                    else -> NeonButton(
                        text = "Jelaskan dengan AI",
                        onClick = onExplain,
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Default.AutoAwesome
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CopyablePayload(text: String) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {},
                onLongClick = {
                    clipboard.setText(AnnotatedString(text))
                    Toast.makeText(context, "Payload disalin.", Toast.LENGTH_SHORT).show()
                }
            )
            .padding(vertical = 2.dp),
        style = MaterialTheme.typography.bodySmall.copy(
            color = TextSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
    )
}

@Composable
private fun DetailField(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    Column {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = NeonGreen,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                color = TextSecondary,
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
                fontSize = if (monospace) 11.sp else 13.sp,
                lineHeight = if (monospace) 16.sp else 19.sp
            )
        )
    }
}


@Composable
private fun BatchProgressCard(
    batch: BatchAiState,
    onCancel: () -> Unit
) {
    NeonCard(background = SurfaceDark, padding = 12.dp) {
        if (batch.isRunning) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = NeonGreen,
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Menganalisis ${batch.current} dari ${batch.total}...",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary
                )
            }
            Spacer(Modifier.height(8.dp))
            val progress = if (batch.total > 0) {
                batch.current.toFloat() / batch.total.toFloat()
            } else {
                0f
            }
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = NeonGreen,
                trackColor = BorderGreen
            )
            Spacer(Modifier.height(10.dp))
            NeonOutlineButton(
                text = "Batalkan",
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth(),
                tint = CriticalRed
            )
        } else if (batch.message != null) {
            MessageBanner(text = batch.message, isError = batch.isError)
        }
    }
}

@Composable
private fun NoApiKeyDialog(
    finding: FindingEntity,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
    onCopyPrompt: () -> Unit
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
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = NeonGreen,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "API Key AI belum diisi",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Isi API Key di Settings untuk meminta AI menjelaskan temuan " +
                        "\"${finding.templateName}\". Atau salin prompt lengkap dan tempel " +
                        "manual ke chatbot AI pilihanmu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NeonOutlineButton(
                        text = "Ke Settings",
                        onClick = onOpenSettings,
                        modifier = Modifier.weight(1f)
                    )
                    NeonOutlineButton(
                        text = "Copy Prompt",
                        onClick = onCopyPrompt,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.ContentCopy
                    )
                }
                Spacer(Modifier.height(8.dp))
                NeonButton(
                    text = "Tutup",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
