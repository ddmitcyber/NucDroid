package com.nucdroid.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nucdroid.app.AppContainer
import com.nucdroid.app.ai.CommandValidator
import com.nucdroid.app.nuclei.NucleiStatus
import com.nucdroid.app.nuclei.ScanStateHolder
import com.nucdroid.app.nuclei.UpdateProgress
import com.nucdroid.app.service.ScanService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PendingScan(
    val command: String,
    val prompt: String,
    val target: String,
    val risk: String,
    val explanation: String
)

data class HomeUiState(
    val prompt: String = "",
    val command: String = "",
    val explanation: String = "",
    val risk: String = "",
    val isGenerating: Boolean = false,
    val streamingRaw: String = "",
    val error: String? = null,
    val info: String? = null,
    val status: NucleiStatus = NucleiStatus(),
    val update: UpdateProgress = UpdateProgress(),
    val pending: PendingScan? = null,
    val manualTarget: String = "",
    val manualFlags: String = "-tags tech,misconfig,exposure -severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10",
    val manualPreview: String = ""
)

class HomeViewModel(private val container: AppContainer) : ViewModel() {

    private val _ui = MutableStateFlow(HomeUiState())
    val ui: StateFlow<HomeUiState> = _ui.asStateFlow()
    val scanState = ScanStateHolder.state
    val settings = container.settingsStore.settings

    init {
        refreshStatus()
        viewModelScope.launch {
            scanState.map { it.running }
                .distinctUntilChanged()
                .drop(1)
                .collect { running ->
                    if (!running) refreshStatus()
                }
        }
        viewModelScope.launch {
            container.scanDraft.collect { draft ->
                if (draft != null) {
                    _ui.update {
                        it.copy(
                            command = draft.command,
                            prompt = draft.prompt,
                            explanation = "Perintah dimuat dari riwayat. Periksa lalu jalankan.",
                            risk = "medium",
                            error = null,
                            info = "Perintah scan ulang siap dijalankan."
                        )
                    }
                    container.scanDraft.value = null
                }
            }
        }
    }

    fun refreshStatus() {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) { container.nucleiManager.getStatus() }
            _ui.update { it.copy(status = status) }
        }
    }

    fun onPromptChange(value: String) {
        _ui.update { it.copy(prompt = value, error = null) }
    }

    fun onCommandChange(value: String) {
        _ui.update { it.copy(command = value, error = null, info = null) }
    }

    fun onManualTargetChange(value: String) {
        _ui.update { it.copy(manualTarget = value, error = null) }
        refreshManualPreview()
    }

    fun onManualFlagsChange(value: String) {
        _ui.update { it.copy(manualFlags = value, error = null) }
        refreshManualPreview()
    }

    private val templatesPath: String
        get() = container.nucleiManager.templatesDir.absolutePath

    private fun preferNarrowTemplates(command: String): String {
        if (command.isBlank()) return command
        val paths = runCatching { container.nucleiManager.resolveTemplatePaths(command) }
            .getOrNull()
            ?: return command
        return CommandValidator.ensureTemplatePaths(command, paths)
    }

    private fun refreshManualPreview() {
        val current = _ui.value
        val prepared = CommandValidator.prepareManual(
            current.manualTarget,
            current.manualFlags,
            container.settingsStore.settings.value.nuclei,
            templatesPath
        )
        _ui.update {
            it.copy(manualPreview = preferNarrowTemplates(prepared.command).ifBlank { prepared.error.orEmpty() })
        }
    }

    fun applyExample(example: String) {
        _ui.update { it.copy(prompt = example, error = null, info = null) }
    }

    fun clearError() {
        _ui.update { it.copy(error = null) }
    }

    fun clearInfo() {
        _ui.update { it.copy(info = null) }
    }

    fun generateCommand() {
        val current = _ui.value
        if (current.isGenerating) return
        if (current.prompt.isBlank()) {
            _ui.update { it.copy(error = "Tulis prompt terlebih dahulu, misalnya: scan https://example.com cari xss.") }
            return
        }

        _ui.update {
            it.copy(
                isGenerating = true,
                streamingRaw = "",
                command = "",
                explanation = "",
                risk = "",
                error = null,
                info = null
            )
        }

        viewModelScope.launch {
            val result = container.aiClient.generateCommand(current.prompt) { delta ->
                _ui.update { state ->
                    state.copy(streamingRaw = (state.streamingRaw + delta).takeLast(6000))
                }
            }
            result.fold(
                onSuccess = { aiResult ->
                    if (aiResult.command.isBlank()) {
                        _ui.update {
                            it.copy(
                                isGenerating = false,
                                streamingRaw = "",
                                command = "",
                                explanation = aiResult.explanation,
                                risk = aiResult.risk,
                                info = aiResult.explanation.ifBlank { "Target belum jelas. Sertakan URL pada prompt." }
                            )
                        }
                    } else {
                        val prepared = CommandValidator.prepare(
                            aiResult.command,
                            container.settingsStore.settings.value.nuclei,
                            templatesPath
                        )
                        val finalCommand = preferNarrowTemplates(prepared.command.ifBlank { aiResult.command })
                        _ui.update {
                            it.copy(
                                isGenerating = false,
                                streamingRaw = "",
                                command = finalCommand,
                                explanation = aiResult.explanation,
                                risk = aiResult.risk,
                                error = if (prepared.valid) null else prepared.error,
                                info = if (prepared.valid) "Perintah siap. Periksa lalu tekan RUN." else null
                            )
                        }
                    }
                },
                onFailure = { error ->
                    _ui.update {
                        it.copy(
                            isGenerating = false,
                            streamingRaw = "",
                            error = error.message ?: "Gagal membuat perintah."
                        )
                    }
                }
            )
        }
    }

    fun requestRun() {
        val current = _ui.value
        if (scanState.value.running) return
        val prepared = CommandValidator.prepare(
            current.command,
            container.settingsStore.settings.value.nuclei,
            templatesPath
        )
        if (!prepared.valid) {
            _ui.update { it.copy(error = prepared.error ?: "Perintah tidak valid.") }
            return
        }
        val finalCommand = preferNarrowTemplates(prepared.command)
        _ui.update {
            it.copy(
                command = finalCommand,
                error = null,
                info = null,
                pending = PendingScan(
                    command = finalCommand,
                    prompt = current.prompt.ifBlank { "Scan keamanan" },
                    target = prepared.target,
                    risk = current.risk.ifBlank { "medium" },
                    explanation = current.explanation
                )
            )
        }
    }

    fun requestManualRun() {
        val current = _ui.value
        if (scanState.value.running) return
        val prepared = CommandValidator.prepareManual(
            current.manualTarget,
            current.manualFlags,
            container.settingsStore.settings.value.nuclei,
            templatesPath
        )
        if (!prepared.valid) {
            _ui.update { it.copy(error = prepared.error ?: "Perintah manual tidak valid.") }
            return
        }
        val finalCommand = preferNarrowTemplates(prepared.command)
        _ui.update {
            it.copy(
                error = null,
                info = null,
                pending = PendingScan(
                    command = finalCommand,
                    prompt = "Mode manual",
                    target = prepared.target,
                    risk = "medium",
                    explanation = "Perintah disusun dari target dan flag manual."
                )
            )
        }
    }

    fun confirmRun() {
        val pending = _ui.value.pending ?: return
        if (!_ui.value.status.ready) {
            _ui.update {
                it.copy(
                    pending = null,
                    error = "Nuclei belum siap. Unduh Nuclei atau periksa binary terlebih dahulu."
                )
            }
            return
        }
        ScanService.start(container.appContext, pending.command, pending.prompt)
        _ui.update {
            it.copy(
                pending = null,
                error = null,
                info = "Pemindaian dimulai di background. Terminal akan menampilkan hasil secara realtime."
            )
        }
    }

    fun cancelPendingRun() {
        _ui.update { it.copy(pending = null) }
    }

    fun stopScan() {
        ScanService.stop(container.appContext)
        _ui.update { it.copy(info = "Membatalkan pemindaian...") }
    }

    /** Preset "Cepat (Tes)": tags tech/misconfig/exposure dengan semua severity. */
    fun applyQuickTestPreset() {
        _ui.update {
            it.copy(
                manualFlags = QUICK_TEST_FLAGS,
                error = null,
                info = "Preset Cepat (Tes) diterapkan."
            )
        }
        refreshManualPreview()
    }

    fun runConnectionTest() {
        if (scanState.value.running) return
        if (!_ui.value.status.ready) {
            _ui.update {
                it.copy(error = "Nuclei belum siap. Unduh Nuclei atau periksa binary terlebih dahulu.")
            }
            return
        }
        ScanService.startTest(container.appContext)
        _ui.update {
            it.copy(
                error = null,
                info = "Tes Koneksi dijalankan ke https://example.com memakai tech-detect.yaml."
            )
        }
    }

    fun downloadNuclei() {
        if (_ui.value.update.active) return
        _ui.update {
            it.copy(
                error = null,
                info = null,
                update = UpdateProgress(true, 1, "Menyiapkan unduhan Nuclei...")
            )
        }
        viewModelScope.launch {
            val result = container.nucleiManager.downloadAndInstallNuclei { progress ->
                _ui.update { it.copy(update = progress) }
            }
            val status = withContext(Dispatchers.IO) { container.nucleiManager.getStatus() }
            result.fold(
                onSuccess = { message ->
                    _ui.update {
                        it.copy(
                            status = status,
                            update = UpdateProgress(false, 100, message),
                            info = message
                        )
                    }
                },
                onFailure = { error ->
                    val message = error.message ?: "Update Nuclei gagal."
                    _ui.update {
                        it.copy(
                            status = status,
                            error = message,
                            update = UpdateProgress(false, 0, "Update gagal.", message)
                        )
                    }
                }
            )
        }
    }

    fun updateTemplates() {
        if (_ui.value.update.active) return
        _ui.update {
            it.copy(
                error = null,
                info = null,
                update = UpdateProgress(true, -1, "Memperbarui templates Nuclei...")
            )
        }
        viewModelScope.launch {
            var lastLine = "Memperbarui templates..."
            val exit = withContext(Dispatchers.IO) {
                container.nucleiManager.updateTemplates({ line ->
                    if (line.isNotBlank()) {
                        lastLine = line.take(140)
                        _ui.update {
                            it.copy(update = UpdateProgress(true, -1, lastLine))
                        }
                    }
                }, container.settingsStore.settings.value.nuclei.useLocalDns)
            }
            val status = withContext(Dispatchers.IO) { container.nucleiManager.getStatus() }
            if (exit == 0) {
                val message = "Templates diperbarui. ${status.templateCount} template tersedia."
                _ui.update {
                    it.copy(
                        status = status,
                        update = UpdateProgress(false, 100, message),
                        info = message
                    )
                }
            } else {
                val message = "Update templates gagal (exit $exit). Periksa koneksi internet."
                _ui.update {
                    it.copy(
                        status = status,
                        update = UpdateProgress(false, 0, "Update templates gagal.", message),
                        error = message
                    )
                }
            }
        }
    }

    companion object {
        const val QUICK_TEST_FLAGS =
            "-tags tech,misconfig,exposure -severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10"
    }
}
