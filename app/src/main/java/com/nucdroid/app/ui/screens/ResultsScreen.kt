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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.nucdroid.app.data.ExportUtils
import com.nucdroid.app.data.local.FindingEntity
import com.nucdroid.app.nuclei.NucleiOutputParser
import com.nucdroid.app.ui.components.EmptyState
import com.nucdroid.app.ui.components.NeonButton
import com.nucdroid.app.ui.components.NeonCard
import com.nucdroid.app.ui.components.NeonOutlineButton
import com.nucdroid.app.ui.components.ScreenHeader
import com.nucdroid.app.ui.components.SeverityBadge
import com.nucdroid.app.ui.components.SmallActionChip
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
import com.nucdroid.app.viewmodel.AnalysisState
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
fun ResultsScreen(factory: NucDroidViewModelFactory) {
    val viewModel: ResultsViewModel = viewModel(factory = factory)
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var expanded by remember { mutableStateOf(setOf<String>()) }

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
                NeonOutlineButton(
                    text = "ANALYZE WITH AI",
                    onClick = {
                        viewModel.analyzeFindings(
                            ui.filtered,
                            "Analisis ${ui.filtered.size} temuan"
                        )
                    },
                    modifier = Modifier.weight(1f),
                    enabled = ui.filtered.isNotEmpty() && !ui.analysis.isAnalyzing,
                    loading = ui.analysis.isAnalyzing,
                    icon = Icons.Default.AutoAwesome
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
                FindingGroupCard(
                    group = group,
                    expanded = isExpanded,
                    onToggle = {
                        expanded = if (isExpanded) expanded - group.key else expanded + group.key
                    },
                    onFindingClick = { viewModel.selectFinding(it) }
                )
            }
        }
    }

    ui.selected?.let { finding ->
        FindingDetailDialog(
            finding = finding,
            onDismiss = { viewModel.selectFinding(null) },
            onCopy = {
                clipboard.setText(AnnotatedString(ExportUtils.findingToText(finding)))
                Toast.makeText(context, "Detail temuan disalin.", Toast.LENGTH_SHORT).show()
            },
            onShare = {
                ExportUtils.shareText(
                    context,
                    "NucDroid: ${finding.templateName}",
                    ExportUtils.findingToText(finding)
                )
            },
            onAnalyze = {
                viewModel.selectFinding(null)
                viewModel.analyzeFindings(
                    listOf(finding),
                    "Analisis: ${finding.templateName}"
                )
            }
        )
    }

    val analysis = ui.analysis
    if (analysis.isAnalyzing || analysis.text.isNotBlank() || analysis.error != null) {
        AnalysisDialog(
            analysis = analysis,
            onDismiss = viewModel::closeAnalysis
        )
    }
}

@Composable
private fun FindingGroupCard(
    group: FindingGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
    onFindingClick: (FindingEntity) -> Unit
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
    }
}

@Composable
private fun FindingDetailDialog(
    finding: FindingEntity,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onAnalyze: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
                .heightIn(max = 720.dp),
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
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                ) {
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
                        text = "SHARE",
                        onClick = onShare,
                        modifier = Modifier.weight(1f),
                        icon = Icons.Default.Share
                    )
                }
                Spacer(Modifier.height(8.dp))
                NeonButton(
                    text = "ANALYZE WITH AI",
                    onClick = onAnalyze,
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Default.AutoAwesome
                )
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
private fun AnalysisDialog(
    analysis: AnalysisState,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = { if (!analysis.isAnalyzing) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
                .heightIn(max = 700.dp),
            shape = RoundedCornerShape(20.dp),
            color = SurfaceVariantDark,
            border = BorderStroke(1.dp, BorderGreen)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = NeonGreen,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = analysis.title.ifBlank { "Analisis AI" },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    IconButton(
                        onClick = onDismiss,
                        enabled = !analysis.isAnalyzing,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Tutup",
                            tint = if (analysis.isAnalyzing) TextMuted else TextSecondary
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = BorderGreen)
                Spacer(Modifier.height(10.dp))

                if (analysis.isAnalyzing && analysis.text.isBlank() && analysis.error == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = NeonGreen,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Menganalisis temuan...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }

                if (analysis.text.isNotBlank()) {
                    SelectionContainer {
                        Column(
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = analysis.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary,
                                lineHeight = 21.sp
                            )
                        }
                    }
                }

                if (analysis.error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = analysis.error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFFFB4AB)
                    )
                }

                if (analysis.isAnalyzing) {
                    Spacer(Modifier.height(12.dp))
                    androidx.compose.material3.LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = NeonGreen,
                        trackColor = BorderGreen
                    )
                }

                Spacer(Modifier.height(12.dp))
                NeonButton(
                    text = if (analysis.isAnalyzing) "MENGANALISIS..." else "TUTUP",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !analysis.isAnalyzing
                )
            }
        }
    }
}
