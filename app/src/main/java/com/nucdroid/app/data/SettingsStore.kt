package com.nucdroid.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.nucdroid.app.ai.NucleiKnowledge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsStore(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            "nucdroid_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings {
        val ai = AiSettings(
            baseUrl = prefs.getString(KEY_BASE_URL, null) ?: "https://api.openai.com/v1",
            apiKey = prefs.getString(KEY_API_KEY, "") ?: "",
            model = prefs.getString(KEY_MODEL, null) ?: "gpt-4o-mini",
            temperature = prefs.getFloat(KEY_TEMPERATURE, 0.2f),
            maxTokens = prefs.getInt(KEY_MAX_TOKENS, 2048),
            systemPrompt = prefs.getString(KEY_SYSTEM_PROMPT, null) ?: NucleiKnowledge.DEFAULT_SYSTEM_PROMPT
        )
        val nuclei = NucleiSettings(
            rateLimit = prefs.getInt(KEY_RATE_LIMIT, 50),
            concurrency = prefs.getInt(KEY_CONCURRENCY, 25),
            timeout = prefs.getInt(KEY_TIMEOUT, 10),
            retries = prefs.getInt(KEY_RETRIES, 1),
            proxy = prefs.getString(KEY_PROXY, "") ?: "",
            headers = prefs.getString(KEY_HEADERS, "") ?: "",
            useLocalDns = prefs.getBoolean(KEY_USE_LOCAL_DNS, false)
        )
        return AppSettings(
            ai = ai,
            nuclei = nuclei,
            loadingAnimation = prefs.getBoolean(KEY_LOADING_ANIMATION, true)
        )
    }

    fun save(settings: AppSettings) {
        prefs.edit()
            .putString(KEY_BASE_URL, settings.ai.baseUrl.trim())
            .putString(KEY_API_KEY, settings.ai.apiKey.trim())
            .putString(KEY_MODEL, settings.ai.model.trim())
            .putFloat(KEY_TEMPERATURE, settings.ai.temperature.coerceIn(0f, 2f))
            .putInt(KEY_MAX_TOKENS, settings.ai.maxTokens.coerceIn(128, 32768))
            .putString(KEY_SYSTEM_PROMPT, settings.ai.systemPrompt)
            .putInt(KEY_RATE_LIMIT, settings.nuclei.rateLimit.coerceIn(1, 1000))
            .putInt(KEY_CONCURRENCY, settings.nuclei.concurrency.coerceIn(1, 200))
            .putInt(KEY_TIMEOUT, settings.nuclei.timeout.coerceIn(1, 120))
            .putInt(KEY_RETRIES, settings.nuclei.retries.coerceIn(0, 10))
            .putString(KEY_PROXY, settings.nuclei.proxy.trim())
            .putString(KEY_HEADERS, settings.nuclei.headers.trim())
            .putBoolean(KEY_USE_LOCAL_DNS, settings.nuclei.useLocalDns)
            .putBoolean(KEY_LOADING_ANIMATION, settings.loadingAnimation)
            .apply()
        _settings.value = settings
    }

    companion object {
        private const val KEY_BASE_URL = "ai_base_url"
        private const val KEY_API_KEY = "ai_api_key"
        private const val KEY_MODEL = "ai_model"
        private const val KEY_TEMPERATURE = "ai_temperature"
        private const val KEY_MAX_TOKENS = "ai_max_tokens"
        private const val KEY_SYSTEM_PROMPT = "ai_system_prompt"
        private const val KEY_RATE_LIMIT = "nuclei_rate_limit"
        private const val KEY_CONCURRENCY = "nuclei_concurrency"
        private const val KEY_TIMEOUT = "nuclei_timeout"
        private const val KEY_RETRIES = "nuclei_retries"
        private const val KEY_PROXY = "nuclei_proxy"
        private const val KEY_HEADERS = "nuclei_headers"
        private const val KEY_USE_LOCAL_DNS = "nuclei_use_local_dns"
        private const val KEY_LOADING_ANIMATION = "ui_loading_animation"
    }
}
