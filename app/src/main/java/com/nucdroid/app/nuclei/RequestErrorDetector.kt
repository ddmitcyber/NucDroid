package com.nucdroid.app.nuclei

/**
 * Mendeteksi baris log Nuclei yang menandakan request ke target gagal.
 * Dipakai untuk membedakan "scan selesai tanpa temuan" dari
 * "scan selesai tetapi tidak bisa menjangkau target".
 */
object RequestErrorDetector {

    private val patterns = listOf(
        "timeout",
        "timed out",
        "port closed or filtered",
        "deadline exceeded",
        "connection refused",
        "connection reset",
        "connection aborted",
        "no such host",
        "no address found for host",
        "name or service not known",
        "temporary failure in name resolution",
        "proxy error",
        "proxyconnect",
        "proxy authentication",
        "dial tcp",
        "network is unreachable",
        "host is unreachable",
        "failed to execute request",
        "could not execute request",
        "error while executing request",
        "error occurred during request",
        "eof",
        "tls handshake"
    )

    const val PORT_TIMEOUT_MESSAGE =
        "Target tidak menjawab di port ini. Coba buka di browser, coba https://, atau ganti jaringan/target."

    fun contains(line: String): Boolean {
        val lower = line.lowercase()
        if (lower.contains("no templates provided")) return false
        return patterns.any { lower.contains(it) }
    }

    /** Error khas saat port target tidak menjawab sama sekali. */
    fun isPortTimeout(line: String): Boolean {
        val lower = line.lowercase()
        return lower.contains("i/o timeout") && lower.contains("port closed or filtered")
    }
}
