package com.nucdroid.app.ai

import com.nucdroid.app.data.AiSettings
import com.nucdroid.app.data.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class AiClient(private val settingsStore: SettingsStore? = null) {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    /** Klien non-streaming untuk analisis temuan (bisa cukup lama). */
    private val chatClient: OkHttpClient = client.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()

    /** Klien Tes Koneksi AI dengan batas waktu total 30 detik. */
    private val testClient: OkHttpClient = client.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun currentAi(): AiSettings = settingsStore?.settings?.value?.ai ?: AiSettings()

    fun normalizeBaseUrl(raw: String): String {
        var value = raw.trim().trimEnd('/')
        if (value.endsWith("/chat/completions")) value = value.removeSuffix("/chat/completions")
        if (value.endsWith("/models")) value = value.removeSuffix("/models")
        return value.trimEnd('/')
    }

    private fun endpoint(baseUrl: String, path: String): String {
        return normalizeBaseUrl(baseUrl) + "/" + path.trimStart('/')
    }

    private fun Request.Builder.authorize(settings: AiSettings): Request.Builder {
        if (settings.apiKey.isNotBlank()) {
            header("Authorization", "Bearer ${settings.apiKey.trim()}")
        }
        return this
    }

    suspend fun fetchModels(settings: AiSettings? = null): Result<List<String>> = withContext(Dispatchers.IO) {
        val ai = settings ?: currentAi()
        try {
            if (normalizeBaseUrl(ai.baseUrl).isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Base URL belum diisi."))
            }
            val request = Request.Builder()
                .url(endpoint(ai.baseUrl, "models"))
                .get()
                .authorize(ai)
                .header("Accept", "application/json")
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException(httpError(response.code, body, ai.model, ai.apiKey))
                    )
                }
                val models = parseModels(body)
                Result.success(models)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException(
                    "Gagal mengambil model: ${sanitize(e.message ?: e.javaClass.simpleName, ai.apiKey)}"
                )
            )
        }
    }

    /**
     * Tes Koneksi AI: kirim pesan singkat ke endpoint chat completions
     * (stream=false, timeout total 30 detik). Waktu respons diukur pemanggil.
     */
    suspend fun testConnection(settings: AiSettings? = null): Result<String> {
        val ai = settings ?: currentAi()
        return chatCompletion(
            httpClient = testClient,
            settings = ai,
            systemPrompt = "Kamu asisten yang ringkas.",
            userPrompt = "Balas dengan kata OK"
        )
    }

    /**
     * Analisis temuan: chat completions non-streaming dengan format OpenAI.
     * Body berisi model, messages [system, user], dan stream=false.
     */
    suspend fun completeChat(
        systemPrompt: String,
        userPrompt: String,
        settings: AiSettings? = null
    ): Result<String> {
        val ai = settings ?: currentAi()
        return chatCompletion(
            httpClient = chatClient,
            settings = ai,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt
        )
    }

    private suspend fun chatCompletion(
        httpClient: OkHttpClient,
        settings: AiSettings,
        systemPrompt: String,
        userPrompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (normalizeBaseUrl(settings.baseUrl).isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Base URL belum diisi."))
            }
            if (settings.model.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Model AI belum diisi. Buka Settings lalu isi nama model.")
                )
            }
            val messagesJson = JSONArray()
                .put(JSONObject().put("role", "system").put("content", systemPrompt))
                .put(JSONObject().put("role", "user").put("content", userPrompt))
            val payload = JSONObject()
                .put("model", settings.model.trim())
                .put("messages", messagesJson)
                .put("stream", false)

            val request = Request.Builder()
                .url(endpoint(settings.baseUrl, "chat/completions"))
                .post(payload.toString().toRequestBody(jsonMediaType))
                .authorize(settings)
                .header("Accept", "application/json")
                .build()

            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException(httpError(response.code, body, settings.model, settings.apiKey))
                    )
                }
                val obj = try {
                    JSONObject(body)
                } catch (e: Exception) {
                    return@withContext Result.failure(
                        IOException("Respons AI bukan JSON valid: ${snippet(body, settings.apiKey)}")
                    )
                }
                val error = obj.optJSONObject("error")
                if (error != null) {
                    val message = error.optString("message").ifBlank { "AI mengembalikan error." }
                    return@withContext Result.failure(
                        IOException(sanitize(message, settings.apiKey))
                    )
                }
                val text = extractMessageText(obj).trim()
                if (text.isBlank()) {
                    return@withContext Result.failure(
                        IOException("Respons AI tidak berisi jawaban: ${snippet(body, settings.apiKey)}")
                    )
                }
                Result.success(text)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val raw = e.message ?: e.javaClass.simpleName
            Result.failure(IllegalStateException("Permintaan AI gagal: ${sanitize(raw, settings.apiKey)}"))
        }
    }

    suspend fun generateCommand(
        prompt: String,
        onDelta: (String) -> Unit
    ): Result<AiCommandResult> {
        val ai = currentAi()
        if (ai.model.isBlank()) {
            return Result.failure(IllegalArgumentException("Model AI belum diisi. Buka Settings lalu pilih model."))
        }
        val system = NucleiKnowledge.buildSystemPrompt(ai.systemPrompt)
        val messages = listOf(
            "system" to system,
            "user" to prompt
        )
        val raw = streamChat(messages, ai, onDelta).getOrElse { return Result.failure(it) }
        return PromptCommandParser.parse(raw)
    }

    suspend fun chatText(
        systemPrompt: String,
        userPrompt: String,
        onDelta: (String) -> Unit
    ): Result<String> {
        val ai = currentAi()
        if (ai.model.isBlank()) {
            return Result.failure(IllegalArgumentException("Model AI belum diisi. Buka Settings lalu pilih model."))
        }
        return streamChat(
            messages = listOf("system" to systemPrompt, "user" to userPrompt),
            settings = ai,
            onDelta = onDelta
        )
    }

    private suspend fun streamChat(
        messages: List<Pair<String, String>>,
        settings: AiSettings,
        onDelta: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (normalizeBaseUrl(settings.baseUrl).isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Base URL belum diisi."))
            }

            val messagesJson = JSONArray()
            messages.forEach { (role, content) ->
                messagesJson.put(
                    JSONObject()
                        .put("role", role)
                        .put("content", content)
                )
            }
            val payload = JSONObject()
                .put("model", settings.model.trim())
                .put("messages", messagesJson)
                .put("temperature", settings.temperature.toDouble())
                .put("max_tokens", settings.maxTokens.coerceIn(128, 32768))
                .put("stream", true)

            val request = Request.Builder()
                .url(endpoint(settings.baseUrl, "chat/completions"))
                .post(payload.toString().toRequestBody(jsonMediaType))
                .authorize(settings)
                .header("Accept", "text/event-stream, application/json")
                .build()

            val call = client.newCall(request)
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val body = response.body?.string().orEmpty()
                        return@withContext Result.failure(
                            IOException(httpError(response.code, body, settings.model, settings.apiKey))
                        )
                    }

                    val source = response.body?.source()
                        ?: return@withContext Result.failure(IOException("Respons AI tidak memiliki body."))
                    val content = StringBuilder()
                    val nonSse = StringBuilder()
                    var sawSse = false

                    while (!source.exhausted()) {
                        coroutineContext.ensureActive()
                        val line = source.readUtf8Line() ?: break
                        val trimmed = line.trim()
                        if (trimmed.startsWith("data:")) {
                            sawSse = true
                            val data = trimmed.removePrefix("data:").trim()
                            if (data.isEmpty()) continue
                            if (data == "[DONE]") break
                            val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                            val streamError = obj.optJSONObject("error")
                            if (streamError != null) {
                                throw IOException(
                                    sanitize(
                                        streamError.optString("message", "AI mengembalikan error."),
                                        settings.apiKey
                                    )
                                )
                            }
                            val delta = extractDelta(obj)
                            if (delta.isNotEmpty()) {
                                content.append(delta)
                                onDelta(delta)
                            }
                        } else if (!sawSse && trimmed.isNotEmpty()) {
                            nonSse.append(line).append('\n')
                        }
                    }

                    if (!sawSse && content.isEmpty() && nonSse.isNotBlank()) {
                        val rawResponse = nonSse.toString()
                        val obj = try {
                            JSONObject(rawResponse)
                        } catch (e: Exception) {
                            return@withContext Result.failure(
                                IOException(
                                    "Respons AI bukan JSON valid: ${snippet(rawResponse, settings.apiKey)}"
                                )
                            )
                        }
                        val error = obj.optJSONObject("error")
                        if (error != null) {
                            throw IOException(
                                sanitize(
                                    error.optString("message", "AI mengembalikan error."),
                                    settings.apiKey
                                )
                            )
                        }
                        val text = extractMessageText(obj)
                        if (text.isNotEmpty()) {
                            content.append(text)
                            onDelta(text)
                        }
                    }

                    val result = content.toString()
                    if (result.isBlank()) {
                        Result.failure(IOException("Respons AI kosong. Periksa model dan Base URL."))
                    } else {
                        Result.success(result)
                    }
                }
            } finally {
                if (!isActive) call.cancel()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val raw = e.message ?: e.javaClass.simpleName
            Result.failure(
                IllegalStateException("Permintaan AI gagal: ${sanitize(raw, settings.apiKey)}")
            )
        }
    }

    private fun extractDelta(obj: JSONObject): String {
        val choices = obj.optJSONArray("choices") ?: return ""
        val choice = choices.optJSONObject(0) ?: return ""
        val delta = choice.optJSONObject("delta")
        val deltaContent = delta?.opt("content")
        val text = contentToString(deltaContent)
        if (text.isNotEmpty()) return text
        val message = choice.optJSONObject("message")
        val messageText = contentToString(message?.opt("content"))
        if (messageText.isNotEmpty()) return messageText
        return choice.optString("text", "")
    }

    private fun extractMessageText(obj: JSONObject): String {
        val choices = obj.optJSONArray("choices") ?: return ""
        val choice = choices.optJSONObject(0) ?: return ""
        val message = choice.optJSONObject("message")
        val messageText = contentToString(message?.opt("content"))
        if (messageText.isNotEmpty()) return messageText
        return contentToString(choice.opt("text"))
    }

    private fun contentToString(value: Any?): String {
        return when (value) {
            null -> ""
            is String -> value
            is JSONArray -> {
                val builder = StringBuilder()
                for (i in 0 until value.length()) {
                    val part = value.opt(i)
                    when (part) {
                        is String -> builder.append(part)
                        is JSONObject -> builder.append(part.optString("text", ""))
                    }
                }
                builder.toString()
            }
            is JSONObject -> value.optString("text", "")
            else -> value.toString()
        }
    }

    private fun parseModels(body: String): List<String> {
        val root = JSONObject(body)
        val result = linkedSetOf<String>()

        fun collect(array: JSONArray?, keys: List<String>) {
            if (array == null) return
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val value = keys.firstNotNullOfOrNull { key ->
                    item.optString(key, "").takeIf { it.isNotBlank() }
                }
                if (value != null) result.add(value)
            }
        }

        collect(root.optJSONArray("data"), listOf("id", "name", "model"))
        collect(root.optJSONArray("models"), listOf("id", "name", "model"))
        return result.sorted()
    }

    private fun httpError(code: Int, body: String, model: String, apiKey: String): String {
        return when (code) {
            401 -> "API Key ditolak server. Cek lagi di Settings."
            404 -> "Model '${model.trim()}' tidak ditemukan di server (HTTP 404). Cek nama model di Settings."
            429 -> "Terlalu banyak request, tunggu sebentar."
            else -> {
                val message = runCatching {
                    val obj = JSONObject(body)
                    val error = obj.optJSONObject("error")
                    error?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: obj.optString("message").takeIf { it.isNotBlank() }
                }.getOrNull() ?: body.take(300).replace("\n", " ").trim()
                "HTTP $code: ${sanitize(message.ifBlank { "permintaan ditolak server" }, apiKey)}"
            }
        }
    }

    /** Potongan respons untuk pesan error, tanpa pernah membocorkan API Key. */
    private fun snippet(body: String, apiKey: String): String {
        val cleaned = sanitize(body.replace("\n", " ").replace("\r", " ").trim(), apiKey)
        return if (cleaned.length > 300) cleaned.take(300) + "..." else cleaned
    }

    companion object {
        /** Hapus API Key dari teks error apa pun sebelum ditampilkan ke pengguna. */
        fun sanitize(message: String, apiKey: String): String {
            var result = message
            val key = apiKey.trim()
            if (key.isNotEmpty()) {
                result = result.replace(key, "***")
            }
            result = Regex("Bearer\\s+[A-Za-z0-9._\\-]+").replace(result, "Bearer ***")
            return result
        }
    }
}
