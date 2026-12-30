package com.nucdroid.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nucdroid.app.AppContainer
import com.nucdroid.app.ai.NucleiKnowledge
import com.nucdroid.app.data.AiSettings
import com.nucdroid.app.data.AppSettings
import com.nucdroid.app.data.NucleiSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiMessage(
    val text: String,
    val isError: Boolean = false
)

data class SettingsUiState(
    val baseUrl: String = "https://api.openai.com/v1",
    val apiKey: String = "",
    val model: String = "gpt-4o-mini",
    val temperature: Float = 0.2f,
    val maxTokens: String = "2048",
    val systemPrompt: String = NucleiKnowledge.DEFAULT_SYSTEM_PROMPT,
    val rateLimit: String = "50",
    val concurrency: String = "25",
    val timeout: String = "10",
    val retries: String = "1",
    val proxy: String = "",
    val headers: String = "",
    val useLocalDns: Boolean = false,
    val loadingAnimation: Boolean = true,
    val models: List<String> = emptyList(),
    val isFetching: Boolean = false,
    val fetchMessage: UiMessage? = null,
    val isTesting: Boolean = false,
    val testMessage: UiMessage? = null,
    val savedMessage: UiMessage? = null
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    private val _ui = MutableStateFlow(loadInitial())
    val ui: StateFlow<SettingsUiState> = _ui.asStateFlow()

    private fun loadInitial(): SettingsUiState {
        val settings = container.settingsStore.settings.value
        return SettingsUiState(
            baseUrl = settings.ai.baseUrl,
            apiKey = settings.ai.apiKey,
            model = settings.ai.model,
            temperature = settings.ai.temperature,
            maxTokens = settings.ai.maxTokens.toString(),
            systemPrompt = settings.ai.systemPrompt,
            rateLimit = settings.nuclei.rateLimit.toString(),
            concurrency = settings.nuclei.concurrency.toString(),
            timeout = settings.nuclei.timeout.toString(),
            retries = settings.nuclei.retries.toString(),
            proxy = settings.nuclei.proxy,
            headers = settings.nuclei.headers,
            useLocalDns = settings.nuclei.useLocalDns,
            loadingAnimation = settings.loadingAnimation
        )
    }

    fun onBaseUrlChange(value: String) {
        _ui.update { it.copy(baseUrl = value, savedMessage = null) }
    }

    fun onApiKeyChange(value: String) {
        _ui.update { it.copy(apiKey = value, savedMessage = null) }
    }

    fun onModelChange(value: String) {
        _ui.update { it.copy(model = value, savedMessage = null) }
    }

    fun onTemperatureChange(value: Float) {
        _ui.update { it.copy(temperature = value.coerceIn(0f, 2f), savedMessage = null) }
    }

    fun onMaxTokensChange(value: String) {
        _ui.update { it.copy(maxTokens = value.filter { ch -> ch.isDigit() }.take(6), savedMessage = null) }
    }

    fun onSystemPromptChange(value: String) {
        _ui.update { it.copy(systemPrompt = value, savedMessage = null) }
    }

    fun onRateLimitChange(value: String) {
        _ui.update { it.copy(rateLimit = value.filter { ch -> ch.isDigit() }.take(4), savedMessage = null) }
    }

    fun onConcurrencyChange(value: String) {
        _ui.update { it.copy(concurrency = value.filter { ch -> ch.isDigit() }.take(3), savedMessage = null) }
    }

    fun onTimeoutChange(value: String) {
        _ui.update { it.copy(timeout = value.filter { ch -> ch.isDigit() }.take(3), savedMessage = null) }
    }

    fun onRetriesChange(value: String) {
        _ui.update { it.copy(retries = value.filter { ch -> ch.isDigit() }.take(2), savedMessage = null) }
    }

    fun onProxyChange(value: String) {
        _ui.update { it.copy(proxy = value, savedMessage = null) }
    }

    fun onHeadersChange(value: String) {
        _ui.update { it.copy(headers = value, savedMessage = null) }
    }

    fun onUseLocalDnsChange(value: Boolean) {
        _ui.update { it.copy(useLocalDns = value, savedMessage = null) }
    }

    fun onLoadingAnimationChange(value: Boolean) {
        _ui.update { it.copy(loadingAnimation = value, savedMessage = null) }
    }

    fun resetSystemPrompt() {
        _ui.update {
            it.copy(
                systemPrompt = NucleiKnowledge.DEFAULT_SYSTEM_PROMPT,
                savedMessage = null
            )
        }
    }

    fun save() {
        val current = _ui.value
        val rate = current.rateLimit.toIntOrNull()
        val concurrency = current.concurrency.toIntOrNull()
        val timeout = current.timeout.toIntOrNull()
        val retries = current.retries.toIntOrNull()
        if (rate == null || concurrency == null || timeout == null || retries == null) {
            _ui.update {
                it.copy(savedMessage = UiMessage("Rate limit, concurrency, timeout, dan retries harus berupa angka.", true))
            }
            return
        }

        val ai = buildAiSettings(current)
        val nuclei = NucleiSettings(
            rateLimit = rate.coerceIn(1, 1000),
            concurrency = concurrency.coerceIn(1, 200),
            timeout = timeout.coerceIn(1, 120),
            retries = retries.coerceIn(0, 10),
            proxy = current.proxy.trim(),
            headers = current.headers.trim(),
            useLocalDns = current.useLocalDns
        )
        container.settingsStore.save(AppSettings(ai, nuclei, current.loadingAnimation))
        _ui.update {
            it.copy(
                baseUrl = ai.baseUrl,
                apiKey = ai.apiKey,
                model = ai.model,
                temperature = ai.temperature,
                maxTokens = ai.maxTokens.toString(),
                systemPrompt = ai.systemPrompt,
                rateLimit = nuclei.rateLimit.toString(),
                concurrency = nuclei.concurrency.toString(),
                timeout = nuclei.timeout.toString(),
                retries = nuclei.retries.toString(),
                proxy = nuclei.proxy,
                headers = nuclei.headers,
                useLocalDns = nuclei.useLocalDns,
                loadingAnimation = current.loadingAnimation,
                savedMessage = UiMessage("Pengaturan tersimpan aman di EncryptedSharedPreferences.")
            )
        }
    }

    fun fetchModels() {
        if (_ui.value.isFetching) return
        val ai = persistAi()
        if (ai.baseUrl.isBlank()) {
            _ui.update { it.copy(fetchMessage = UiMessage("Base URL belum diisi.", true)) }
            return
        }
        _ui.update { it.copy(isFetching = true, fetchMessage = null) }
        viewModelScope.launch {
            val result = container.aiClient.fetchModels(ai)
            result.fold(
                onSuccess = { models ->
                    _ui.update { state ->
                        val nextModel = if (state.model.isBlank()) models.firstOrNull() ?: "" else state.model
                        state.copy(
                            isFetching = false,
                            models = models,
                            model = nextModel,
                            fetchMessage = UiMessage(
                                if (models.isEmpty()) "Koneksi berhasil, tetapi daftar model kosong. Ketik model secara manual."
                                else "${models.size} model ditemukan. Pilih dari dropdown atau ketik manual, lalu tekan Simpan."
                            )
                        )
                    }
                },
                onFailure = { error ->
                    _ui.update {
                        it.copy(
                            isFetching = false,
                            fetchMessage = UiMessage(error.message ?: "Gagal mengambil model.", true)
                        )
                    }
                }
            )
        }
    }

    fun testConnection() {
        if (_ui.value.isTesting) return
        val ai = persistAi()
        if (ai.baseUrl.isBlank()) {
            _ui.update { it.copy(testMessage = UiMessage("Base URL belum diisi.", true)) }
            return
        }
        if (ai.model.isBlank()) {
            _ui.update { it.copy(testMessage = UiMessage("Nama model belum diisi.", true)) }
            return
        }
        _ui.update { it.copy(isTesting = true, testMessage = null) }
        viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            val result = container.aiClient.testConnection(ai)
            val elapsedMs = System.currentTimeMillis() - startedAt
            result.fold(
                onSuccess = { reply ->
                    val shortReply = reply.replace("\n", " ").trim().take(80)
                    _ui.update {
                        it.copy(
                            isTesting = false,
                            testMessage = UiMessage(
                                "Tes koneksi AI berhasil (${elapsedMs} ms). Balasan: $shortReply"
                            )
                        )
                    }
                },
                onFailure = { error ->
                    _ui.update {
                        it.copy(
                            isTesting = false,
                            testMessage = UiMessage(
                                "Tes koneksi AI gagal (${elapsedMs} ms): ${error.message ?: "Koneksi gagal."}",
                                true
                            )
                        )
                    }
                }
            )
        }
    }

    private fun persistAi(): AiSettings {
        val ai = buildAiSettings(_ui.value)
        container.settingsStore.save(container.settingsStore.settings.value.copy(ai = ai))
        _ui.update {
            it.copy(
                baseUrl = ai.baseUrl,
                apiKey = ai.apiKey,
                model = ai.model,
                maxTokens = ai.maxTokens.toString(),
                systemPrompt = ai.systemPrompt
            )
        }
        return ai
    }

    private fun buildAiSettings(state: SettingsUiState): AiSettings {
        return AiSettings(
            baseUrl = state.baseUrl.trim(),
            apiKey = state.apiKey.trim(),
            model = state.model.trim(),
            temperature = state.temperature.coerceIn(0f, 2f),
            maxTokens = state.maxTokens.toIntOrNull()?.coerceIn(128, 32768) ?: 2048,
            systemPrompt = state.systemPrompt.ifBlank { NucleiKnowledge.DEFAULT_SYSTEM_PROMPT }
        )
    }
}
