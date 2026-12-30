package com.nucdroid.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nucdroid.app.nuclei.ScanStateHolder
import com.nucdroid.app.nuclei.TemplateCategory
import com.nucdroid.app.nuclei.TemplateFile
import com.nucdroid.app.nuclei.UpdateProgress
import com.nucdroid.app.ui.components.ClickableCard
import com.nucdroid.app.ui.components.EmptyState
import com.nucdroid.app.ui.components.NeonCard
import com.nucdroid.app.ui.components.NeonOutlineButton
import com.nucdroid.app.ui.components.NeonProgressBar
import com.nucdroid.app.ui.components.ScreenHeader
import com.nucdroid.app.ui.components.StatusBadge
import com.nucdroid.app.ui.formatBytes
import com.nucdroid.app.ui.theme.BorderGreen
import com.nucdroid.app.ui.theme.CriticalRed
import com.nucdroid.app.ui.theme.NeonGreen
import com.nucdroid.app.ui.theme.NeonTeal
import com.nucdroid.app.ui.theme.SurfaceDark
import com.nucdroid.app.ui.theme.SurfaceVariantDark
import com.nucdroid.app.ui.theme.TextMuted
import com.nucdroid.app.ui.theme.TextPrimary
import com.nucdroid.app.ui.theme.TextSecondary
import com.nucdroid.app.viewmodel.NucDroidViewModelFactory
import com.nucdroid.app.viewmodel.TemplatesViewModel

@Composable
fun TemplatesScreen(factory: NucDroidViewModelFactory) {
    val viewModel: TemplatesViewModel = viewModel(factory = factory)
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val scan by ScanStateHolder.state.collectAsStateWithLifecycle()
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            ScreenHeader(
                title = "Templates",
                subtitle = "Kategori template Nuclei di folder internal aplikasi"
            )
        }

        item {
            NeonCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Total Templates",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                        Text(
                            text = "${ui.totalTemplates} file YAML",
                            style = MaterialTheme.typography.titleLarge,
                            color = NeonGreen
                        )
                    }
                    StatusBadge(
                        text = when {
                            ui.update.active -> "SEDANG MENGUNDUH"
                            ui.totalTemplates > 0 -> "SIAP"
                            else -> "BELUM DIDOWNLOAD"
                        },
                        color = when {
                            ui.update.active -> NeonTeal
                            ui.totalTemplates > 0 -> NeonGreen
                            else -> TextMuted
                        },
                        showDot = false
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "FOLDER TEMPLATE",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
                Spacer(Modifier.height(2.dp))
                SelectionContainer {
                    Text(
                        text = ui.templateDir.ifBlank { "-" },
                        style = MaterialTheme.typography.bodySmall,
                        color = NeonGreen,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
                Spacer(Modifier.height(10.dp))
                NeonOutlineButton(
                    text = "DOWNLOAD / UPDATE TEMPLATE",
                    onClick = viewModel::updateTemplates,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !ui.update.active && !scan.running,
                    loading = ui.update.active,
                    icon = Icons.Default.Refresh
                )
                if (ui.totalTemplates > 0) {
                    Spacer(Modifier.height(8.dp))
                    NeonOutlineButton(
                        text = "HAPUS TEMPLATE",
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !ui.update.active && !scan.running,
                        icon = Icons.Default.Delete,
                        tint = CriticalRed
                    )
                }
                if (ui.totalTemplates == 0 && !ui.update.active) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Belum ada template. Tekan Download / Update Template untuk menjalankan nuclei -update-templates ke folder aplikasi.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }

        if (ui.update.active || ui.update.message.isNotBlank()) {
            item { TemplateUpdateCard(ui.update) }
        }

        if (ui.update.active && ui.log.isNotEmpty()) {
            item {
                NeonCard(background = SurfaceDark) {
                    Text(
                        text = "LOG UPDATE",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonGreen,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = ui.log.takeLast(6).joinToString("\n"),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 15.sp
                    )
                }
            }
        }

        if (ui.categories.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Default.Folder,
                    title = "Memuat kategori...",
                    subtitle = "Kategori template akan muncul setelah data selesai dibaca."
                )
            }
        } else {
            items(items = ui.categories, key = { it.path }) { category ->
                CategoryCard(category = category, onClick = { viewModel.openCategory(category) })
            }
        }
    }

    ui.selectedCategory?.let { category ->
        CategoryDialog(
            category = category,
            files = ui.files,
            loading = ui.loadingFiles,
            onFileClick = viewModel::openFile,
            onDismiss = viewModel::closeCategory
        )
    }

    ui.selectedFile?.let { file ->
        YamlDialog(
            file = file,
            content = ui.fileContent,
            loading = ui.loadingFile,
            onDismiss = viewModel::closeFile
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = SurfaceVariantDark,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = { Text("Hapus semua template?") },
            text = {
                Text(
                    "Sebanyak ${ui.totalTemplates} file template di folder aplikasi akan dihapus. " +
                        "Scan berikutnya perlu mengunduh ulang template."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        viewModel.deleteTemplates()
                    }
                ) {
                    Text("HAPUS", color = CriticalRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("BATAL", color = NeonGreen)
                }
            }
        )
    }
}

@Composable
private fun TemplateUpdateCard(update: UpdateProgress) {
    val isError = update.error != null
    val color = when {
        isError -> CriticalRed
        update.active -> NeonGreen
        else -> NeonTeal
    }
    NeonCard(borderColor = color.copy(alpha = 0.45f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = when {
                    update.active -> "MEMPERBARUI TEMPLATES"
                    isError -> "UPDATE GAGAL"
                    else -> "UPDATE SELESAI"
                },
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
private fun CategoryCard(
    category: TemplateCategory,
    onClick: () -> Unit
) {
    ClickableCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = NeonGreen.copy(alpha = 0.08f),
                border = BorderStroke(1.dp, BorderGreen)
            ) {
                Icon(
                    imageVector = Icons.Default.Folder,
                    contentDescription = null,
                    tint = NeonGreen,
                    modifier = Modifier
                        .padding(10.dp)
                        .size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = category.path,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp
                )
                Text(
                    text = categoryDescription(category.path),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${category.count} template",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (category.count > 0) NeonGreen else TextMuted,
                    fontWeight = FontWeight.Bold
                )
            }
            Icon(
                imageVector = Icons.Default.KeyboardArrowRight,
                contentDescription = "Buka kategori",
                tint = TextMuted
            )
        }
    }
}

private fun categoryDescription(path: String): String {
    return when (path) {
        "http/cves" -> "CVE dan kerentanan yang memiliki ID CVE"
        "http/vulnerabilities" -> "XSS, SQLi, LFI, SSRF, RCE, open redirect, dan lainnya"
        "http/exposures" -> "File atau direktori sensitif yang terekspos"
        "http/misconfiguration" -> "Salah konfigurasi server, header, CORS, dan debug endpoint"
        "http/default-logins" -> "Kredensial default panel admin, database, dan perangkat"
        "http/takeovers" -> "Subdomain takeover dan dangling DNS"
        "dns" -> "Resolusi DNS, zone transfer, wildcard, dan informasi DNS"
        "ssl" -> "Sertifikat TLS, masa berlaku, cipher, dan kelemahan TLS"
        "network" -> "Port dan layanan jaringan"
        else -> "Kategori template Nuclei"
    }
}

@Composable
private fun CategoryDialog(
    category: TemplateCategory,
    files: List<TemplateFile>,
    loading: Boolean,
    onFileClick: (TemplateFile) -> Unit,
    onDismiss: () -> Unit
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = category.path,
                            style = MaterialTheme.typography.titleLarge,
                            color = TextPrimary,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "${category.count} template YAML",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup", tint = TextSecondary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = BorderGreen)
                Spacer(Modifier.height(6.dp))

                when {
                    loading -> {
                        Row(
                            modifier = Modifier.padding(vertical = 24.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = NeonGreen,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("Memuat daftar template...", color = TextSecondary)
                        }
                    }

                    files.isEmpty() -> {
                        Text(
                            text = "Tidak ada file YAML di kategori ini. Jalankan Update Templates terlebih dahulu.",
                            modifier = Modifier.padding(vertical = 20.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 520.dp)
                        ) {
                            items(items = files, key = { it.relativePath }) { file ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onFileClick(file) }
                                        .padding(vertical = 9.dp)
                                ) {
                                    Text(
                                        text = file.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = file.relativePath,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = formatBytes(file.sizeBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextMuted
                                        )
                                    }
                                }
                                HorizontalDivider(color = BorderGreen.copy(alpha = 0.45f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YamlDialog(
    file: TemplateFile,
    content: String?,
    loading: Boolean,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .heightIn(max = 760.dp),
            shape = RoundedCornerShape(20.dp),
            color = SurfaceVariantDark,
            border = BorderStroke(1.dp, BorderGreen)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = file.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = file.relativePath,
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonGreen,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Tutup", tint = TextSecondary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = BorderGreen)
                Spacer(Modifier.height(8.dp))

                if (loading) {
                    Row(
                        modifier = Modifier.padding(vertical = 24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = NeonGreen,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Membaca YAML...", color = TextSecondary)
                    }
                } else {
                    SelectionContainer {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 600.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Text(
                                text = content ?: "Template tidak dapat dibaca.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
