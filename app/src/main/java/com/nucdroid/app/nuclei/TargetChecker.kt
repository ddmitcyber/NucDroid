package com.nucdroid.app.nuclei

import com.nucdroid.app.ai.CommandValidator
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException

data class TargetCheckResult(
    val target: String,
    val reachable: Boolean,
    val statusCode: Int? = null,
    val elapsedMs: Long = 0L,
    val errorType: String? = null,
    val detail: String? = null,
    val summary: String = "",
    val certificateTrusted: Boolean? = null,
    val certificateNote: String? = null
)

/**
 * Cek sederhana sebelum scan: HTTP GET ke target memakai ScannerHttpClient
 * (trust-all untuk target scan, timeout 5 detik, redirect maksimal 5x termasuk
 * http -> https). Hasilnya memberi tahu pengguna apakah target bisa dijangkau
 * dan kondisi sertifikatnya sebelum Nuclei memuat template.
 */
object TargetChecker {

    private const val TIMEOUT_SECONDS = ScannerHttpClient.TIMEOUT_SECONDS.toLong()

    private val client = ScannerHttpClient.newClient()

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
        var current = target
        var redirects = 0
        while (true) {
            val request = Request.Builder()
                .url(current)
                .get()
                .header("User-Agent", "NucDroid-TargetCheck")
                .build()
            val response = try {
                client.newCall(request).execute()
            } catch (e: Exception) {
                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                return classify(e, elapsed).copy(target = target)
            }

            var nextUrl: String? = null
            var result: TargetCheckResult? = null
            response.use { resp ->
                val code = resp.code
                if (code in 300..399) {
                    if (redirects >= ScannerHttpClient.MAX_REDIRECTS) {
                        val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                        result = TargetCheckResult(
                            target = target,
                            reachable = false,
                            statusCode = code,
                            elapsedMs = elapsed,
                            errorType = "REDIRECT",
                            detail = "Redirect melebihi batas ${ScannerHttpClient.MAX_REDIRECTS}x.",
                            summary = "Redirect melebihi batas ${ScannerHttpClient.MAX_REDIRECTS}x (${elapsed}ms)."
                        )
                    } else {
                        val next = ScannerHttpClient.resolveRedirect(current, resp.header("Location"))
                        if (next != null) {
                            nextUrl = next
                        } else {
                            val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                            result = TargetCheckResult(
                                target = target,
                                reachable = false,
                                statusCode = code,
                                elapsedMs = elapsed,
                                errorType = "REDIRECT",
                                detail = "Location redirect tidak valid.",
                                summary = "Redirect tidak valid (${elapsed}ms)."
                            )
                        }
                    }
                } else {
                    result = successResult(target, current, code, startedAt)
                }
            }
            result?.let { return it }
            val next = nextUrl
            if (next == null) {
                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                return TargetCheckResult(
                    target = target,
                    reachable = false,
                    elapsedMs = elapsed,
                    errorType = "REDIRECT",
                    summary = "Redirect gagal (${elapsed}ms)."
                )
            }
            current = next
            redirects++
        }
    }

    private fun successResult(
        target: String,
        finalUrl: String,
        code: Int,
        startedAt: Long
    ): TargetCheckResult {
        val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
        val isHttps = finalUrl.startsWith("https://", ignoreCase = true)
        val certIssue = if (isHttps) {
            val uri = runCatching { URI(finalUrl) }.getOrNull()
            val host = uri?.host
            if (!host.isNullOrBlank()) {
                val port = if (uri.port > 0) uri.port else 443
                ScannerHttpClient.validateCertificate(host, port)
            } else null
        } else null
        val certNote = when {
            !isHttps -> "Sertifikat: tidak berlaku (HTTP tanpa TLS)."
            certIssue != null -> "Sertifikat: bermasalah/tidak terpercaya, diterima mode scanner — $certIssue"
            else -> "Sertifikat: valid."
        }
        return TargetCheckResult(
            target = target,
            reachable = true,
            statusCode = code,
            elapsedMs = elapsed,
            detail = "HTTP $code dalam ${elapsed}ms",
            summary = "Target terjangkau: HTTP $code, waktu respons ${elapsed}ms. $certNote",
            certificateTrusted = if (!isHttps) null else certIssue == null,
            certificateNote = certNote
        )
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
