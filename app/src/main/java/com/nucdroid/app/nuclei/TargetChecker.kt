package com.nucdroid.app.nuclei

import com.nucdroid.app.ai.CommandValidator
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

data class TargetCheckResult(
    val target: String,
    val reachable: Boolean,
    val statusCode: Int? = null,
    val elapsedMs: Long = 0L,
    val errorType: String? = null,
    val detail: String? = null,
    val summary: String = ""
)

/**
 * Cek sederhana sebelum scan: HTTP GET ke target dengan timeout total 10 detik.
 * Hasilnya memberi tahu pengguna apakah target bisa dijangkau sebelum Nuclei
 * memuat template dan memulai pemindaian panjang.
 */
object TargetChecker {

    private const val TIMEOUT_SECONDS = 10L

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun check(rawTarget: String): TargetCheckResult {
        val target = CommandValidator.normalizeTarget(rawTarget)
        if (target.isBlank() || target == "-") {
            return TargetCheckResult(
                target = rawTarget,
                reachable = false,
                errorType = "URL",
                detail = "Target kosong atau tidak valid.",
                summary = "Target kosong atau tidak valid."
            )
        }
        val startedAt = System.currentTimeMillis()
        return try {
            val request = Request.Builder()
                .url(target)
                .get()
                .header("User-Agent", "NucDroid-TargetCheck")
                .build()
            client.newCall(request).execute().use { response ->
                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                val code = response.code
                TargetCheckResult(
                    target = target,
                    reachable = true,
                    statusCode = code,
                    elapsedMs = elapsed,
                    detail = "HTTP $code dalam ${elapsed}ms",
                    summary = "Target terjangkau: HTTP $code, waktu respons ${elapsed}ms."
                )
            }
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
            val classified = classify(e, elapsed)
            classified.copy(target = target)
        }
    }

    private fun classify(error: Exception, elapsedMs: Long): TargetCheckResult {
        val raw = error.message?.takeIf { it.isNotBlank() }
            ?: error.javaClass.simpleName
        val (type, human) = when {
            error is SocketTimeoutException || error is InterruptedIOException ||
                raw.contains("timeout", ignoreCase = true) ||
                raw.contains("timed out", ignoreCase = true) -> "TIMEOUT" to
                "Timeout: target tidak menjawab dalam ${TIMEOUT_SECONDS} detik."
            error is UnknownHostException ||
                raw.contains("Unable to resolve host", ignoreCase = true) ||
                raw.contains("no address found", ignoreCase = true) -> "DNS" to
                "DNS gagal: host tidak ditemukan."
            error is ConnectException ||
                raw.contains("Connection refused", ignoreCase = true) -> "REFUSED" to
                "Connection refused: koneksi ditolak target."
            error is SSLException -> "SSL" to "SSL/TLS gagal: $raw"
            error is IllegalArgumentException -> "URL" to "URL tidak valid: $raw"
            error is IOException -> "IO" to "Gagal terhubung: $raw"
            else -> "ERROR" to "Gagal: ${error.javaClass.simpleName}: $raw"
        }
        return TargetCheckResult(
            target = "",
            reachable = false,
            elapsedMs = elapsedMs,
            errorType = type,
            detail = raw,
            summary = "$human (${elapsedMs}ms)"
        )
    }
}
