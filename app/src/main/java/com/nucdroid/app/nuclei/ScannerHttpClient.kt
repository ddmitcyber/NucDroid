package com.nucdroid.app.nuclei

import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * HTTP client khusus untuk berinteraksi dengan TARGET SCAN yang dimasukkan pengguna
 * (crawler DAST, verifikasi fallback, dan tombol Cek Target).
 *
 * Sengaja memakai trust-all: aplikasi pentest harus tetap bisa memeriksa target
 * yang sertifikatnya bermasalah (self-signed, expired, atau rantai CA tidak dikenal),
 * sama seperti Nuclei/Burp/ZAP. Klien ini TIDAK boleh dipakai untuk update template,
 * download binary Nuclei, atau request ke server lain (itu tetap memakai client
 * dengan validasi TLS normal di NucleiManager/AiClient).
 */
object ScannerHttpClient {

    const val TIMEOUT_SECONDS = 5
    const val MAX_REDIRECTS = 5

    private val trustAllManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private val trustAllSocketFactory: SSLSocketFactory = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf<TrustManager>(trustAllManager), SecureRandom())
    }.socketFactory

    private val trustAllHostnameVerifier = HostnameVerifier { _, _ -> true }

    fun newClient(proxyUrl: String? = null): OkHttpClient {
        return OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .sslSocketFactory(trustAllSocketFactory, trustAllManager)
            .hostnameVerifier(trustAllHostnameVerifier)
            .connectTimeout(TIMEOUT_SECONDS.toLong(), TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS.toLong(), TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS.toLong(), TimeUnit.SECONDS)
            .callTimeout(TIMEOUT_SECONDS.toLong(), TimeUnit.SECONDS)
            // Redirect diikuti manual oleh pemanggil agar bisa dibatasi MAX_REDIRECTS
            // dan redirect http -> https ikut ditangani.
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .apply {
                if (!proxyUrl.isNullOrBlank()) {
                    val uri = runCatching { URI(proxyUrl) }.getOrNull()
                    val host = uri?.host
                    val port = uri?.port ?: -1
                    if (!host.isNullOrBlank() && port > 0) {
                        proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port)))
                    }
                }
            }
            .build()
    }

    /**
     * Validasi normal (trust store sistem + hostname) ke host:port. Mengembalikan
     * pesan error jika rantai sertifikat/hostname ditolak, atau null jika valid
     * atau kegagalannya murni jaringan (yang akan dilaporkan oleh request utama).
     */
    fun validateCertificate(host: String, port: Int): String? {
        var rawSocket: Socket? = null
        var sslSocket: SSLSocket? = null
        return try {
            rawSocket = Socket()
            rawSocket.connect(InetSocketAddress(host, port), TIMEOUT_SECONDS * 1000)
            rawSocket.soTimeout = TIMEOUT_SECONDS * 1000
            val factory = SSLContext.getDefault().socketFactory
            sslSocket = factory.createSocket(rawSocket, host, port, true) as SSLSocket
            val params = sslSocket.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            sslSocket.sslParameters = params
            sslSocket.startHandshake()
            null
        } catch (error: Exception) {
            if (isCertificateProblem(error)) {
                error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
            } else {
                null
            }
        } finally {
            runCatching { sslSocket?.close() }
            runCatching { rawSocket?.close() }
        }
    }

    private fun isCertificateProblem(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is CertificateException || current is SSLHandshakeException) return true
            current = current.cause
        }
        val message = error.message.orEmpty().lowercase()
        return message.contains("certificate") ||
            message.contains("certpath") ||
            message.contains("pkix") ||
            message.contains("hostname")
    }

    /** Resolusi Location redirect terhadap URL saat ini, termasuk http -> https. */
    fun resolveRedirect(currentUrl: String, location: String?): String? {
        val ref = location?.trim().orEmpty()
        if (ref.isEmpty()) return null
        return runCatching {
            val base = URI(currentUrl)
            val resolved = base.resolve(ref.replace(" ", "%20"))
            val scheme = resolved.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            if (resolved.host.isNullOrBlank()) return null
            resolved.toString().substringBefore('#')
        }.getOrNull()
    }
}
