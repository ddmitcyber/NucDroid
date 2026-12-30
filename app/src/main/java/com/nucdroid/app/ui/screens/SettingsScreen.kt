package com.nucdroid.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nucdroid.app.ui.components.MessageBanner
import com.nucdroid.app.ui.components.NeonButton
import com.nucdroid.app.ui.components.NeonCard
import com.nucdroid.app.ui.components.NeonOutlineButton
import com.nucdroid.app.ui.components.ScreenHeader
import com.nucdroid.app.ui.components.SectionLabel
import com.nucdroid.app.ui.components.neonTextFieldColors
import com.nucdroid.app.ui.theme.BorderGreen
import com.nucdroid.app.ui.theme.NeonGreen
import com.nucdroid.app.ui.theme.TextMuted
import com.nucdroid.app.ui.theme.TextPrimary
import com.nucdroid.app.ui.theme.TextSecondary
import com.nucdroid.app.viewmodel.NucDroidViewModelFactory
import com.nucdroid.app.viewmodel.SettingsViewModel
import java.util.Locale

@Composable
fun SettingsScreen(factory: NucDroidViewModelFactory) {
    val viewModel: SettingsViewModel = viewModel(factory = factory)
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    var showApiKey by rememberSaveable { mutableStateOf(false) }
    var modelMenuExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        ScreenHeader(
            title = "Settings",
            subtitle = "Konfigurasi AI provider dan default pemindaian Nuclei"
        )
        Spacer(Modifier.height(14.dp))

        SectionLabel("Koneksi AI")
        NeonCard {
            NeonField(
                label = "Base URL",
                value = ui.baseUrl,
                onValueChange = viewModel::onBaseUrlChange,
                placeholder = "https://api.openai.com/v1",
                keyboardType = KeyboardType.Uri
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "OpenAI: https://api.openai.com/v1  •  OpenRouter: https://openrouter.ai/api/v1\nGroq: https://api.groq.com/openai/v1  •  Ollama: http://10.0.2.2:11434/v1",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                lineHeight = 17.sp
            )

            Spacer(Modifier.height(10.dp))
            NeonField(
                label = "API Key",
                value = ui.apiKey,
                onValueChange = viewModel::onApiKeyChange,
                placeholder = "sk-... (boleh kosong untuk Ollama lokal)",
                keyboardType = KeyboardType.Password,
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showApiKey = !showApiKey }) {
                        Icon(
                            imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showApiKey) "Sembunyikan API key" else "Tampilkan API key",
                            tint = TextSecondary
                        )
                    }
                }
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "API Key disimpan terenkripsi dengan EncryptedSharedPreferences dan tidak pernah ditampilkan di log.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                lineHeight = 17.sp
            )

            Spacer(Modifier.height(10.dp))
            Box(modifier = Modifier.fillMaxWidth()) {
                NeonField(
                    label = "Model",
                    value = ui.model,
                    onValueChange = viewModel::onModelChange,
                    placeholder = "gpt-4o-mini",
                    trailingIcon = {
                        IconButton(
                            onClick = { modelMenuExpanded = true },
                            enabled = ui.models.isNotEmpty()
                        ) {
                            Icon(
                                imageVector = Icons.Default.ArrowDropDown,
                                contentDescription = "Pilih model",
                                tint = if (ui.models.isNotEmpty()) NeonGreen else TextMuted
                            )
                        }
                    }
                )
                DropdownMenu(
                    expanded = modelMenuExpanded,
                    onDismissRequest = { modelMenuExpanded = false }
                ) {
                    ui.models.forEach { model ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = model,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = TextPrimary
                                )
                            },
                            onClick = {
                                viewModel.onModelChange(model)
                                modelMenuExpanded = false
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (ui.models.isEmpty()) {
                    "Tekan Fetch Models untuk memuat daftar model, atau ketik nama model secara manual."
                } else {
                    "${ui.models.size} model tersedia. Pilih dari dropdown atau ketik manual."
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                lineHeight = 17.sp
            )

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeonOutlineButton(
                    text = "FETCH MODELS",
                    onClick = viewModel::fetchModels,
                    modifier = Modifier.weight(1f),
                    enabled = !ui.isFetching && !ui.isTesting,
                    loading = ui.isFetching
                )
                NeonOutlineButton(
                    text = "TEST CONNECTION",
                    onClick = viewModel::testConnection,
                    modifier = Modifier.weight(1f),
                    enabled = !ui.isFetching && !ui.isTesting,
                    loading = ui.isTesting,
                    tint = NeonGreen
                )
            }

            ui.fetchMessage?.let { message ->
                Spacer(Modifier.height(10.dp))
                MessageBanner(text = message.text, isError = message.isError)
            }
            ui.testMessage?.let { message ->
                Spacer(Modifier.height(10.dp))
                MessageBanner(text = message.text, isError = message.isError)
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionLabel("Parameter AI")
        NeonCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Temperature",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                    Text(
                        text = "Nilai rendah lebih patuh format JSON. 0.0 - 2.0",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )
                }
                Text(
                    text = String.format(Locale.US, "%.2f", ui.temperature),
                    style = MaterialTheme.typography.titleMedium,
                    color = NeonGreen,
                    fontFamily = FontFamily.Monospace
                )
            }
            Slider(
                value = ui.temperature,
                onValueChange = viewModel::onTemperatureChange,
                valueRange = 0f..2f,
                steps = 19,
                colors = SliderDefaults.colors(
                    thumbColor = NeonGreen,
                    activeTrackColor = NeonGreen,
                    inactiveTrackColor = BorderGreen,
                    activeTickColor = BorderGreen,
                    inactiveTickColor = BorderGreen
                )
            )

            Spacer(Modifier.height(6.dp))
            NeonField(
                label = "Max Tokens",
                value = ui.maxTokens,
                onValueChange = viewModel::onMaxTokensChange,
                placeholder = "2048",
                keyboardType = KeyboardType.Number
            )

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "System Prompt",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary
                )
                TextButton(onClick = viewModel::resetSystemPrompt) {
                    Text(
                        text = "RESET DEFAULT",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonGreen,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            NeonField(
                label = "Prompt sistem (bisa diedit)",
                value = ui.systemPrompt,
                onValueChange = viewModel::onSystemPromptChange,
                placeholder = "System prompt...",
                minLines = 7,
                maxLines = 14,
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    color = TextSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Kontrak output JSON dan aturan keamanan NucDroid selalu ditambahkan otomatis di belakang system prompt ini.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                lineHeight = 17.sp
            )
        }

        Spacer(Modifier.height(16.dp))
        SectionLabel("Default Nuclei")
        NeonCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeonField(
                    label = "Rate Limit",
                    value = ui.rateLimit,
                    onValueChange = viewModel::onRateLimitChange,
                    placeholder = "50",
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f)
                )
                NeonField(
                    label = "Concurrency",
                    value = ui.concurrency,
                    onValueChange = viewModel::onConcurrencyChange,
                    placeholder = "25",
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NeonField(
                    label = "Timeout (detik)",
                    value = ui.timeout,
                    onValueChange = viewModel::onTimeoutChange,
                    placeholder = "10",
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f)
                )
                NeonField(
                    label = "Retries",
                    value = ui.retries,
                    onValueChange = viewModel::onRetriesChange,
                    placeholder = "1",
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(8.dp))
            NeonField(
                label = "Proxy (opsional)",
                value = ui.proxy,
                onValueChange = viewModel::onProxyChange,
                placeholder = "http://127.0.0.1:8080",
                keyboardType = KeyboardType.Uri
            )

            Spacer(Modifier.height(8.dp))
            NeonField(
                label = "Custom Header (opsional)",
                value = ui.headers,
                onValueChange = viewModel::onHeadersChange,
                placeholder = "User-Agent: Mozilla/5.0\nX-Scope: authorized",
                minLines = 3,
                maxLines = 6,
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    color = TextPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Satu header per baris dengan format Nama: Nilai. Dikirim ke nuclei sebagai flag -H. Default hanya ditambahkan jika flag belum ada pada perintah.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                lineHeight = 17.sp
            )
        }

        Spacer(Modifier.height(16.dp))
        SectionLabel("Perilaku Scan")
        NeonCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Gunakan Resolver DNS Lokal",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Default NONAKTIF. Aktifkan hanya jika DNS perangkat bermasalah; argumen -proxy hanya ditambahkan saat toggle ini ON.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        lineHeight = 17.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = ui.useLocalDns,
                    onCheckedChange = viewModel::onUseLocalDnsChange,
                    colors = neonSwitchColors()
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Animasi Loading",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Radar scan, teks status berganti, dan efek typewriter di terminal. Default AKTIF.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        lineHeight = 17.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = ui.loadingAnimation,
                    onCheckedChange = viewModel::onLoadingAnimationChange,
                    colors = neonSwitchColors()
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        NeonButton(
            text = "SIMPAN PENGATURAN",
            onClick = viewModel::save,
            modifier = Modifier.fillMaxWidth()
        )

        ui.savedMessage?.let { message ->
            Spacer(Modifier.height(10.dp))
            MessageBanner(text = message.text, isError = message.isError)
        }

        Spacer(Modifier.height(28.dp))
    }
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
private fun NeonField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingIcon: (@Composable () -> Unit)? = null,
    minLines: Int = 1,
    maxLines: Int = if (minLines == 1) 1 else 6,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary)
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = { if (placeholder.isNotBlank()) Text(placeholder, color = TextMuted) },
        singleLine = minLines == 1,
        minLines = minLines,
        maxLines = maxLines,
        textStyle = textStyle,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = visualTransformation,
        trailingIcon = trailingIcon,
        shape = RoundedCornerShape(12.dp),
        colors = neonTextFieldColors()
    )
}
