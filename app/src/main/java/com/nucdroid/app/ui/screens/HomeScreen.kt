package com.nucdroid.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nucdroid.app.nuclei.DastCrawler
import com.nucdroid.app.nuclei.ScanPhase
import com.nucdroid.app.nuclei.ScanState
import com.nucdroid.app.nuclei.TemplatePreset
import com.nucdroid.app.nuclei.UpdateProgress
import com.nucdroid.app.ui.components.CommandActionRow
import com.nucdroid.app.ui.components.EmptyState
import com.nucdroid.app.ui.components.MessageBanner
import com.nucdroid.app.ui.components.NeonButton
import com.nucdroid.app.ui.components.NeonCard
import com.nucdroid.app.ui.components.NeonOutlineButton
import com.nucdroid.app.ui.components.NeonProgressBar
import com.nucdroid.app.ui.components.PromptChip
import com.nucdroid.app.ui.components.RiskBadge
import com.nucdroid.app.ui.components.ScanAnimationCard
import com.nucdroid.app.ui.components.ScreenHeader
import com.nucdroid.app.ui.components.SectionLabel
import com.nucdroid.app.ui.components.StatusBadge
import com.nucdroid.app.ui.components.TerminalView
import com.nucdroid.app.ui.components.neonTextFieldColors
import com.nucdroid.app.ui.formatDurationPrecise
import com.nucdroid.app.ui.zeroFindingsExplanation
import com.nucdroid.app.ui.theme.BorderGreen
import com.nucdroid.app.ui.theme.CriticalRed
import com.nucdroid.app.ui.theme.HighOrange
import com.nucdroid.app.ui.theme.LowBlue
import com.nucdroid.app.ui.theme.MediumYellow
import com.nucdroid.app.ui.theme.NeonGreen
import com.nucdroid.app.ui.theme.NeonTeal
import com.nucdroid.app.ui.theme.SurfaceDark
import com.nucdroid.app.ui.theme.SurfaceVariantDark
import com.nucdroid.app.ui.theme.TextMuted
import com.nucdroid.app.ui.theme.TextPrimary
import com.nucdroid.app.ui.theme.TextSecondary
import com.nucdroid.app.viewmodel.HomeUiState
import com.nucdroid.app.viewmodel.HomeViewModel
import com.nucdroid.app.viewmodel.NucDroidViewModelFactory
import com.nucdroid.app.viewmodel.PendingScan

private val EXAMPLE_PROMPTS = listOf(
    "Cepat (Tes)" to "scan https://example.com cepat tes tags tech misconfig exposure semua severity rate 50 concurrency 25 timeout 10",
    "XSS" to "scan https://example.com cari xss severity high critical",
    "SQLi" to "scan https://example.com cari sqli severity high critical",
    "CVE" to "scan https://example.com cek kerentanan CVE terbaru severity high critical",
    "Exposed Files" to "scan https://example.com cari exposed files dan sensitive files severity medium high critical",
    "Takeover" to "scan https://example.com cek subdomain takeover severity high critical",
    "Full Scan" to "scan https://example.com lakukan full scan semua kategori semua severity info low medium high critical dengan rate cepat"
)

@Composable
fun HomeScreen(
    factory: NucDroidViewModelFactory,
    onOpenResults: () -> Unit
) {
    val viewModel: HomeViewModel = viewModel(factory = factory)
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val scan by viewModel.scanState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val animationsEnabled = settings.loadingAnimation
    var mode by rememberSaveable { mutableStateOf("ai") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        ScreenHeader(
            title = "NucDroid",
            subtitle = "AI-Powered Nuclei Scanner untuk Android"
        )
        Spacer(Modifier.height(14.dp))

        NucleiStatusCard(
            ui = ui,
            scan = scan,
            scanRunning = scan.running,
            onRefresh = viewModel::refreshStatus,
            onDownload = viewModel::downloadNuclei,
            onUpdateTemplates = viewModel::updateTemplates,
            onTestConnection = viewModel::runConnectionTest
        )

        if (ui.update.active || ui.update.message.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            UpdateCard(ui.update)
        }

        Spacer(Modifier.height(14.dp))
        ModeTabs(mode = mode, onModeChange = { mode = it })

        Spacer(Modifier.height(12.dp))
        TargetCheckCard(ui = ui)
        if (ui.checkingTarget || ui.targetCheck != null) {
            Spacer(Modifier.height(12.dp))
        }
        if (mode == "ai") {
            AiSection(ui = ui, scan = scan, viewModel = viewModel)
        } else {
            ManualSection(ui = ui, scan = scan, viewModel = viewModel)
        }

        if (ui.error != null) {
            Spacer(Modifier.height(10.dp))
            MessageBanner(
                text = ui.error.orEmpty(),
                isError = true,
                onDismiss = viewModel::clearError
            )
        }
        if (ui.info != null) {
            Spacer(Modifier.height(10.dp))
            MessageBanner(
                text = ui.info.orEmpty(),
                isError = false,
                onDismiss = viewModel::clearInfo
            )
        }

        if (scan.phase != ScanPhase.IDLE) {
            Spacer(Modifier.height(14.dp))
            SectionLabel("Status Pemindaian")
            ScanAnimationCard(
                scan = scan,
                animationsEnabled = animationsEnabled,
                onCancel = viewModel::stopScan
            )
        }

        Spacer(Modifier.height(16.dp))
        SectionLabel("Terminal Realtime")
        TerminalView(
            lines = scan.terminalLines,
            running = scan.running,
            animationsEnabled = animationsEnabled
        )

        if (scan.finishedAt != null && !scan.running && scan.phase != ScanPhase.IDLE) {
            Spacer(Modifier.height(12.dp))
            ScanSummaryCard(scan = scan, onOpenResults = onOpenResults)
        }

        Spacer(Modifier.height(28.dp))
    }

    ui.pending?.let { pending ->
        ConfirmScanDialog(
            pending = pending,
            nucleiReady = ui.status.ready,
            onConfirm = viewModel::confirmRun,
            onDismiss = viewModel::cancelPendingRun
        )
    }
}

@Composable
private fun TargetCheckCard(ui: HomeUiState) {
    val result = ui.targetCheck
    if (!ui.checkingTarget && result == null) return
    val color = when {
        ui.checkingTarget -> NeonTeal
        result?.reachable == true -> NeonGreen
        else -> CriticalRed
    }
    NeonCard(borderColor = color.copy(alpha = 0.5f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        ui.checkingTarget -> "MEMERIKSA TARGET..."
                        result?.reachable == true -> "TARGET TERJANGKAU"
                        else -> "TARGET TIDAK TERJANGKAU"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = color,
                    fontWeight = FontWeight.Bold
                )
                if (result != null) {
                    Spacer(Modifier.height(4.dp))
                    if (result.reachable) {
                        Text(
                            text = "Status code: HTTP ${result.statusCode ?: "-"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "Waktu respons: ${result.elapsedMs} ms",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        result.certificateNote?.takeIf { it.isNotBlank() }?.let { note ->
                            Text(
                                text = note,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (result.certificateTrusted == false) MediumYellow else TextSecondary,
                                lineHeight = 17.sp
                            )
                        }
                    } else {
                        Text(
                            text = "Error: ${result.errorType ?: "ERROR"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = CriticalRed
                        )
                        Text(
                            text = result.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            lineHeight = 17.sp
                        )
                    }
                } else {
                    Text(
                        text = "Menghubungi target dengan timeout 5 detik...",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
            if (ui.checkingTarget) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = NeonTeal,
                    strokeWidth = 2.dp
                )
            } else if (result?.reachable == true) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = NeonGreen,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = CriticalRed,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun NucleiStatusCard(
    ui: HomeUiState,
    scan: ScanState,
    scanRunning: Boolean,
    onRefresh: () -> Unit,
    onDownload: () -> Unit,
    onUpdateTemplates: () -> Unit,
    onTestConnection: () -> Unit
) {
    val status = ui.status
    val statusColor = when {
        !status.checked -> TextMuted
        status.ready -> NeonGreen
        else -> CriticalRed
    }
    val title = when {
        !status.checked -> "Memeriksa Nuclei..."
        status.ready -> "Nuclei Ready"
        else -> "Nuclei Not Found"
    }
    val updatingNuclei = ui.update.active && !ui.update.message.contains("template", ignoreCase = true)
    val updatingTemplates = ui.update.active && ui.update.message.contains("template", ignoreCase = true)

    NeonCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (status.ready) NeonGreen else TextPrimary
                )
                val detail = when {
                    !status.checked -> "Menjalankan nuclei -version..."
                    status.ready -> buildString {
                        append("v")
                        append(status.version ?: "?")
                        if (status.source.isNotBlank()) {
                            append("  •  ")
                            append(status.source)
                        }
                    }
                    else -> status.message ?: "Binary nuclei tidak tersedia."
                }
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            if (!status.checked) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = NeonGreen,
                    strokeWidth = 2.dp
                )
            } else {
                IconButton(
                    onClick = onRefresh,
                    enabled = !ui.update.active && !scanRunning
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Periksa ulang",
                        tint = if (ui.update.active || scanRunning) TextMuted else NeonGreen
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusBadge(
                text = "Templates: ${status.templateCount}",
                color = NeonTeal,
                showDot = false
            )
            if (status.checked) {
                StatusBadge(
                    text = if (status.ready) "ARM64" else "BELUM SIAP",
                    color = if (status.ready) NeonGreen else CriticalRed,
                    showDot = false
                )
            }
        }

        if (status.checked && !status.ready) {
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CriticalRed.copy(alpha = 0.08f),
                border = BorderStroke(1.dp, CriticalRed.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Panduan Download Nuclei",
                        style = MaterialTheme.typography.titleSmall,
                        color = CriticalRed
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "1. Tekan tombol Download Nuclei. Aplikasi mengambil rilis arm64 dari GitHub ProjectDiscovery/nuclei.\n" +
                            "2. Alternatif manual: letakkan libnuclei.so (Linux arm64 static) di app/src/main/jniLibs/arm64-v8a/ lalu build ulang APK.\n" +
                            "3. Setelah Nuclei siap, tekan Update Templates untuk mengunduh template ke folder aplikasi.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        lineHeight = 18.sp
                    )
                }
            }
        } else if (status.ready && status.templateCount == 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Templates belum tersedia. Tekan Update Templates sebelum memulai scan.",
                style = MaterialTheme.typography.bodySmall,
                color = HighOrange
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeonOutlineButton(
                text = if (status.ready) "Update Nuclei" else "Download Nuclei",
                onClick = onDownload,
                modifier = Modifier.weight(1f),
                enabled = !ui.update.active && !scanRunning,
                loading = updatingNuclei
            )
            NeonOutlineButton(
                text = "Update Templates",
                onClick = onUpdateTemplates,
                modifier = Modifier.weight(1f),
                enabled = !ui.update.active && !scanRunning && status.ready,
                loading = updatingTemplates
            )
        }
        Spacer(Modifier.height(8.dp))
        NeonOutlineButton(
            text = if (scanRunning && scan.isTest) "TES KONEKSI BERJALAN..." else "TES KONEKSI",
            onClick = onTestConnection,
            modifier = Modifier.fillMaxWidth(),
            enabled = status.ready && !ui.update.active && !scanRunning,
            loading = scanRunning && scan.isTest,
            icon = Icons.Default.NetworkCheck,
            tint = NeonTeal
        )
    }
}

@Composable
private fun UpdateCard(update: UpdateProgress) {
    val isError = update.error != null
    val title = when {
        update.active -> "PROSES UPDATE"
        isError -> "UPDATE GAGAL"
        else -> "UPDATE SELESAI"
    }
    val color = when {
        isError -> CriticalRed
        update.active -> NeonGreen
        else -> NeonTeal
    }
    NeonCard(borderColor = color.copy(alpha = 0.45f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = color,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            if (update.active) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = NeonGreen,
                    strokeWidth = 2.dp
                )
            } else if (!isError) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = NeonTeal,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (update.active) {
            Spacer(Modifier.height(8.dp))
            NeonProgressBar(percent = update.percent)
        }
        if (update.message.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = update.message,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) Color(0xFFFFB4AB) else TextSecondary
            )
        }
        if (update.error != null && update.error != update.message) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = update.error,
                style = MaterialTheme.typography.bodySmall,
                color = CriticalRed
            )
        }
    }
}

@Composable
private fun ModeTabs(
    mode: String,
    onModeChange: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(SurfaceDark)
            .border(1.dp, BorderGreen, RoundedCornerShape(13.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ModeTab(
            text = "AI SCAN",
            selected = mode == "ai",
            onClick = { onModeChange("ai") },
            icon = Icons.Default.AutoAwesome,
            modifier = Modifier.weight(1f)
        )
        ModeTab(
            text = "MANUAL",
            selected = mode == "manual",
            onClick = { onModeChange("manual") },
            icon = Icons.Default.Build,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ModeTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(9.dp),
        color = if (selected) NeonGreen.copy(alpha = 0.14f) else Color.Transparent
    ) {
        Row(
            modifier = Modifier.padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) NeonGreen else TextMuted,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) NeonGreen else TextSecondary,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun AiSection(
    ui: HomeUiState,
    scan: ScanState,
    viewModel: HomeViewModel
) {
    SectionLabel("Prompt Bahasa Natural")
    OutlinedTextField(
        value = ui.prompt,
        onValueChange = viewModel::onPromptChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = {
            Text(
                text = "Contoh: scan https://example.com cari xss dan sqli severity high critical",
                color = TextMuted
            )
        },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
        minLines = 4,
        maxLines = 8,
        shape = RoundedCornerShape(14.dp),
        colors = neonTextFieldColors()
    )

    Spacer(Modifier.height(10.dp))
    Text(
        text = "Contoh cepat",
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted
    )
    Spacer(Modifier.height(6.dp))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        EXAMPLE_PROMPTS.forEach { (label, prompt) ->
            PromptChip(text = label, onClick = { viewModel.applyExample(prompt) })
        }
    }

    Spacer(Modifier.height(12.dp))
    NeonButton(
        text = if (ui.isGenerating) "AI SEDANG MENULIS..." else "GENERATE COMMAND",
        onClick = viewModel::generateCommand,
        modifier = Modifier.fillMaxWidth(),
        enabled = !ui.isGenerating && !scan.running,
        loading = ui.isGenerating,
        icon = Icons.Default.AutoAwesome
    )

    if (ui.isGenerating || ui.streamingRaw.isNotBlank()) {
        Spacer(Modifier.height(10.dp))
        NeonCard(background = SurfaceDark) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ui.isGenerating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = NeonGreen,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = "STREAMING AI",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonGreen,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = ui.streamingRaw.ifBlank { "Menghubungi model AI..." }.takeLast(1400),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
        }
    }

    Spacer(Modifier.height(14.dp))
    SectionLabel("Perintah Nuclei")
    NeonCard {
        OutlinedTextField(
            value = ui.command,
            onValueChange = viewModel::onCommandChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Command (bisa diedit)") },
            placeholder = { Text("Belum ada perintah. Tekan Generate Command.", color = TextMuted) },
            textStyle = MaterialTheme.typography.bodySmall.copy(
                color = NeonGreen,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 18.sp
            ),
            minLines = 3,
            maxLines = 8,
            shape = RoundedCornerShape(12.dp),
            colors = neonTextFieldColors()
        )

        if (ui.explanation.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Top) {
                RiskBadge(risk = ui.risk.ifBlank { "low" })
                Spacer(Modifier.width(8.dp))
                Text(
                    text = ui.explanation,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        NeonOutlineButton(
            text = if (ui.checkingTarget) "MEMERIKSA TARGET..." else "CEK TARGET",
            onClick = viewModel::checkCommandTarget,
            modifier = Modifier.fillMaxWidth(),
            enabled = ui.command.isNotBlank() && !ui.checkingTarget && !scan.running,
            loading = ui.checkingTarget,
            icon = Icons.Default.NetworkCheck,
            tint = NeonTeal
        )

        Spacer(Modifier.height(10.dp))
        CommandActionRow(
            scan = scan,
            canRun = ui.command.isNotBlank() && ui.status.ready && !ui.checkingTarget,
            onRun = viewModel::requestRun,
            onStop = viewModel::stopScan
        )

        if (!ui.status.ready) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Nuclei belum siap. Unduh Nuclei terlebih dahulu sebelum menjalankan scan.",
                style = MaterialTheme.typography.bodySmall,
                color = HighOrange
            )
        }
    }
}

@Composable
private fun ManualSection(
    ui: HomeUiState,
    scan: ScanState,
    viewModel: HomeViewModel
) {
    SectionLabel("Target")
    OutlinedTextField(
        value = ui.manualTarget,
        onValueChange = viewModel::onManualTargetChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("https://example.com", color = TextMuted) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
        shape = RoundedCornerShape(12.dp),
        colors = neonTextFieldColors()
    )

    Spacer(Modifier.height(8.dp))
    NeonOutlineButton(
        text = if (ui.checkingTarget) "MEMERIKSA TARGET..." else "CEK TARGET",
        onClick = viewModel::checkManualTarget,
        modifier = Modifier.fillMaxWidth(),
        enabled = ui.manualTarget.isNotBlank() && !ui.checkingTarget && !scan.running,
        loading = ui.checkingTarget,
        icon = Icons.Default.NetworkCheck,
        tint = NeonTeal
    )

    Spacer(Modifier.height(10.dp))
    SectionLabel("Preset Scan")
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        PromptChip(text = "Cepat", onClick = viewModel::applyQuickTestPreset)
        PromptChip(text = "Kerentanan", onClick = viewModel::applyVulnerabilitiesPreset)
        PromptChip(text = "Misconfig + Exposure", onClick = viewModel::applyMisconfigExposurePreset)
        PromptChip(text = "CVE", onClick = viewModel::applyCvePreset)
        PromptChip(text = "Default Login", onClick = viewModel::applyDefaultLoginPreset)
        PromptChip(text = "DAST / Fuzzing (SQLi, XSS)", onClick = viewModel::applyDastPreset)
    }
    if (ui.presetEstimate != null) {
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = NeonTeal.copy(alpha = 0.08f),
            border = BorderStroke(1.dp, NeonTeal.copy(alpha = 0.35f))
        ) {
            Text(
                text = "Perkiraan: ${ui.presetEstimate}",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = NeonTeal,
                lineHeight = 17.sp
            )
        }
    }
    if (ui.presetNote != null) {
        Spacer(Modifier.height(6.dp))
        val noteColor = if (ui.presetWarningLevel == com.nucdroid.app.nuclei.TemplatePreset.WarningLevel.YELLOW) {
            MediumYellow
        } else {
            HighOrange
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = noteColor.copy(alpha = 0.10f),
            border = BorderStroke(1.dp, noteColor.copy(alpha = 0.4f))
        ) {
            Text(
                text = ui.presetNote,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = noteColor,
                lineHeight = 17.sp
            )
        }
    }

    if (ui.manualPreset == TemplatePreset.DAST) {
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = NeonTeal.copy(alpha = 0.08f),
            border = BorderStroke(1.dp, NeonTeal.copy(alpha = 0.35f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cari parameter otomatis",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Crawler mencari URL berparameter sebelum DAST. Matikan untuk memakai target apa adanya (-u).",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted,
                        lineHeight = 15.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = ui.dastAutoCrawl,
                    onCheckedChange = viewModel::onDastAutoCrawlChange,
                    colors = neonSwitchColors()
                )
            }
        }
    }

    Spacer(Modifier.height(10.dp))
    SectionLabel("Flag Nuclei")
    OutlinedTextField(
        value = ui.manualFlags,
        onValueChange = viewModel::onManualFlagsChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("-tags xss,sqli -severity high,critical", color = TextMuted) },
        textStyle = MaterialTheme.typography.bodySmall.copy(
            color = NeonGreen,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp
        ),
        minLines = 3,
        maxLines = 6,
        shape = RoundedCornerShape(12.dp),
        colors = neonTextFieldColors()
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = "Tulis flag tanpa kata nuclei. Target otomatis ditambahkan sebagai -u (default http:// bila tanpa skema). Flag -jsonl -nc -duc -ni dan default dari Settings ditambahkan otomatis. Preset memakai subfolder template sempit, tanpa -tags.",
        style = MaterialTheme.typography.bodySmall,
        color = TextMuted,
        lineHeight = 17.sp
    )

    Spacer(Modifier.height(12.dp))
    SectionLabel("Preview Perintah")
    NeonCard {
        Text(
            text = ui.manualPreview.ifBlank { "Isi target untuk melihat preview perintah." },
            style = MaterialTheme.typography.bodySmall,
            color = if (ui.manualPreview.startsWith("nuclei ")) NeonGreen else TextMuted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 18.sp
        )
        Spacer(Modifier.height(12.dp))
        CommandActionRow(
            scan = scan,
            canRun = ui.manualPreview.startsWith("nuclei ") && ui.status.ready && !ui.checkingTarget,
            onRun = viewModel::requestManualRun,
            onStop = viewModel::stopScan
        )
        if (!ui.status.ready) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Nuclei belum siap. Unduh Nuclei terlebih dahulu.",
                style = MaterialTheme.typography.bodySmall,
                color = HighOrange
            )
        }
    }
}

@Composable
private fun ConfirmScanDialog(
    pending: PendingScan,
    nucleiReady: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceVariantDark,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        shape = RoundedCornerShape(20.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (pending.targetWarning != null) HighOrange else NeonGreen,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (pending.targetWarning != null) "Peringatan Target" else "Konfirmasi Scan",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Perintah berikut akan dijalankan di background melalui Foreground Service.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                NeonCard(background = SurfaceDark, padding = 10.dp) {
                    Text(
                        text = pending.command,
                        style = MaterialTheme.typography.bodySmall,
                        color = NeonGreen,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 17.sp
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RiskBadge(risk = pending.risk)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Target: ${pending.target}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                if (pending.explanation.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = pending.explanation,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                if (pending.targetCheckSummary != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Cek target: ${pending.targetCheckSummary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (pending.targetWarning != null) HighOrange else NeonTeal
                    )
                }
                if (pending.targetWarning != null) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = HighOrange.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, HighOrange.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "${pending.targetWarning}\n\nLanjutkan scan meskipun target tidak terjangkau?",
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = HighOrange,
                            lineHeight = 18.sp
                        )
                    }
                }
                if (pending.presetEstimate != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Perkiraan: ${pending.presetEstimate}",
                        style = MaterialTheme.typography.bodySmall,
                        color = NeonTeal,
                        lineHeight = 18.sp
                    )
                }
                if (pending.presetNote != null) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = HighOrange.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, HighOrange.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = pending.presetNote,
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = HighOrange,
                            lineHeight = 18.sp
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Pastikan Anda memiliki izin untuk memindai target tersebut. Scan dapat dihentikan kapan saja dengan tombol STOP.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
                if (!nucleiReady) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Nuclei belum siap. Tutup dialog lalu unduh Nuclei terlebih dahulu.",
                        style = MaterialTheme.typography.bodySmall,
                        color = HighOrange
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = nucleiReady,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = NeonGreen,
                    contentColor = Color(0xFF001A00),
                    disabledContainerColor = NeonGreen.copy(alpha = 0.2f)
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (pending.targetWarning != null) "LANJUT SCAN" else "JALANKAN SCAN",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun neonSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = NeonGreen,
    checkedTrackColor = NeonGreen.copy(alpha = 0.35f),
    checkedBorderColor = NeonGreen,
    uncheckedThumbColor = TextMuted,
    uncheckedTrackColor = BorderGreen.copy(alpha = 0.35f),
    uncheckedBorderColor = BorderGreen
)

@Composable
private fun ScanSummaryCard(
    scan: ScanState,
    onOpenResults: () -> Unit
) {
    val isTest = scan.isTest
    val warning = scan.warning
    val zeroFindings = !isTest && scan.phase == ScanPhase.COMPLETED &&
        scan.findingCount == 0 && warning == null
    val color = when {
        isTest && scan.testSucceeded == true -> NeonGreen
        isTest && scan.testSucceeded == false -> CriticalRed
        scan.phase == ScanPhase.COMPLETED && warning != null -> MediumYellow
        zeroFindings -> LowBlue
        scan.phase == ScanPhase.COMPLETED -> HighOrange
        scan.phase == ScanPhase.CANCELLED -> HighOrange
        else -> CriticalRed
    }
    val portTimeout = warning?.contains("Target tidak menjawab di port ini") == true
    val title = when {
        isTest && scan.testSucceeded == true -> "TES BERHASIL"
        isTest && scan.testSucceeded == false -> "TES GAGAL"
        scan.phase == ScanPhase.COMPLETED && portTimeout -> "Target Tidak Menjawab"
        scan.phase == ScanPhase.COMPLETED && warning == DastCrawler.FUZZING_NOT_RUNNING_MESSAGE ->
            "Fuzzing Tidak Berjalan"
        scan.phase == ScanPhase.COMPLETED && warning != null -> "0 Temuan, Ada Error Request"
        zeroFindings -> "0 Temuan — Bukan Berarti Aman"
        scan.phase == ScanPhase.COMPLETED -> "Pemindaian Selesai"
        scan.phase == ScanPhase.CANCELLED -> "Pemindaian Dibatalkan"
        else -> "Pemindaian Gagal"
    }
    val badge = when {
        isTest && scan.testSucceeded == true -> "OK"
        isTest && scan.testSucceeded == false -> "FAILED"
        scan.phase == ScanPhase.COMPLETED && warning != null -> "WARNING"
        zeroFindings -> "INFO"
        else -> scan.phase.name
    }
    val message = when {
        isTest && scan.testSucceeded == true ->
            "TES BERHASIL: Nuclei, DNS, internet, dan parser normal."
        isTest && scan.testSucceeded == false ->
            "TES GAGAL: ${scan.error ?: "cek terminal untuk error asli dari Nuclei."}"
        warning != null -> warning
        scan.error != null -> scan.error
        zeroFindings -> zeroFindingsExplanation(scan.presetId)
        else -> null
    }

    NeonCard(borderColor = color.copy(alpha = 0.55f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = color
                )
                Text(
                    text = "${scan.findingCount} temuan  •  exit ${scan.exitCode ?: "?"}  •  ${scan.jsonCount} JSON",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                if (scan.executedTemplates != null) {
                    Text(
                        text = "Template dieksekusi: ${scan.executedTemplates}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                if (scan.httpConnections != null) {
                    Text(
                        text = "HTTP connections: ${scan.httpConnections}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                val appDuration = scan.finishedAt?.let { finished ->
                    if (scan.startedAt > 0L && finished >= scan.startedAt) finished - scan.startedAt else null
                }
                Text(
                    text = "Durasi Nuclei: ${formatDurationPrecise(scan.nucleiDurationMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Text(
                    text = "Durasi total aplikasi: ${formatDurationPrecise(appDuration)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            StatusBadge(
                text = badge,
                color = color,
                showDot = false
            )
        }
        if (message != null) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = color.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
            ) {
                Text(
                    text = message,
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (color == CriticalRed) Color(0xFFFFB4AB) else color,
                    lineHeight = 17.sp
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        NeonButton(
            text = "LIHAT HASIL",
            onClick = onOpenResults,
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Default.List
        )
    }
}
