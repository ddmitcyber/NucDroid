package com.nucdroid.app.data

data class AiSettings(
    val baseUrl: String = "https://api.openai.com/v1",
    val apiKey: String = "",
    val model: String = "gpt-4o-mini",
    val temperature: Float = 0.2f,
    val maxTokens: Int = 2048,
    val systemPrompt: String = ""
)

data class NucleiSettings(
    val rateLimit: Int = 50,
    val concurrency: Int = 25,
    val timeout: Int = 10,
    val retries: Int = 1,
    val proxy: String = "",
    val headers: String = "",
    val useLocalDns: Boolean = false
)

data class AppSettings(
    val ai: AiSettings = AiSettings(),
    val nuclei: NucleiSettings = NucleiSettings(),
    val loadingAnimation: Boolean = true
)

data class ScanDraft(
    val command: String,
    val prompt: String
)
