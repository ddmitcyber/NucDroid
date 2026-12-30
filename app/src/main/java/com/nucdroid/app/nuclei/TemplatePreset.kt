package com.nucdroid.app.nuclei

/**
 * Preset scan yang selalu memakai subfolder/file template sempit (tidak pernah
 * memakai folder root nuclei-templates). Dengan begitu Nuclei tidak perlu
 * mem-parsing seluruh 14.955 file template sebelum mulai mengirim request.
 */
enum class TemplatePreset(
    val id: String,
    val label: String,
    val folders: List<String>,
    val files: List<String> = emptyList(),
    val flags: String,
    val note: String? = null,
    val durationHint: String,
    val warningLevel: WarningLevel = WarningLevel.NONE
) {
    /**
     * Cepat: hanya file template spesifik. Target < 30 detik dan < 300 request.
     * Jika nama file persisnya berbeda di versi template pengguna, file mirip
     * di subfolder yang sama dicari otomatis; yang tidak ada dilewati.
     */
    QUICK(
        id = "quick",
        label = "Cepat",
        folders = listOf(
            "http/technologies",
            "http/misconfiguration",
            "http/exposures"
        ),
        files = listOf(
            "http/technologies/tech-detect.yaml",
            "http/technologies/waf-detect.yaml",
            "http/misconfiguration/http-missing-security-headers.yaml",
            "http/misconfiguration/missing-cookie-samesite-strict.yaml",
            "http/exposures/configs/git-config.yaml",
            "http/exposures/files/env-file.yaml",
            "http/exposures/backups/backup-files.yaml"
        ),
        flags = "-severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
        note = null,
        durationHint = "target selesai < 30 detik"
    ),
    VULNERABILITIES(
        id = "vuln",
        label = "Kerentanan",
        folders = listOf(
            "http/vulnerabilities",
            "http/exposures"
        ),
        flags = "-severity low,medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
        note = "Preset Kerentanan menjalankan template vulnerabilities + exposures tanpa severity info. " +
            "Jumlah template ribuan sehingga proses bisa memakan beberapa menit di HP.",
        durationHint = "perkiraan beberapa menit (bergantung target)",
        warningLevel = WarningLevel.WARN
    ),
    MISCONFIG_EXPOSURE(
        id = "misconfig",
        label = "Misconfig + Exposure",
        folders = listOf(
            "http/misconfiguration",
            "http/exposures"
        ),
        flags = "-severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
        note = "Preset Misconfig + Exposure memuat folder misconfiguration dan exposures. " +
            "Ratusan template, perkiraan 1–3 menit di HP.",
        durationHint = "perkiraan 1–3 menit",
        warningLevel = WarningLevel.WARN
    ),
    CVE(
        id = "cve",
        label = "CVE",
        folders = listOf("http/cves"),
        flags = "-severity medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
        note = "Preset CVE berisi 4943 template. Loading awal lama di HP; gunakan saat perangkat siap dan koneksi stabil.",
        durationHint = "loading lama di HP (4943 template)",
        warningLevel = WarningLevel.YELLOW
    ),
    DEFAULT_LOGIN(
        id = "login",
        label = "Default Login",
        folders = listOf("http/default-logins"),
        flags = "-severity low,medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
        note = "Preset Default Login memuat folder default-logins tanpa severity info.",
        durationHint = "perkiraan < 1 menit",
        warningLevel = WarningLevel.NONE
    );

    enum class WarningLevel { NONE, WARN, YELLOW }

    fun estimateText(templateCount: Int): String {
        val count = if (templateCount > 0) "$templateCount template" else "template belum ditemukan"
        return "$count • $durationHint"
    }

    companion object {
        fun fromId(id: String?): TemplatePreset? =
            entries.firstOrNull { it.id == id || it.name.equals(id, ignoreCase = true) }
    }
}
