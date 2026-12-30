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
    val warningLevel: WarningLevel = WarningLevel.NONE,
    /** Folder pendamping yang ikut dijalankan bila ada (mis. folder dast untuk -dast). */
    val companionFolders: List<String> = emptyList(),
    /** Nama folder yang dicari rekursif bila folder utama tidak ada. */
    val fallbackFolderNames: List<String> = emptyList()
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
            "http/exposures/configs/laravel-env.yaml",
            "http/exposures/configs/exposed-gitignore.yaml"
        ),
        flags = "-insecure -severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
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
        flags = "-insecure -severity low,medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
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
        flags = "-insecure -severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
        note = "Preset Misconfig + Exposure memuat folder misconfiguration dan exposures. " +
            "Ratusan template, perkiraan 1–3 menit di HP.",
        durationHint = "perkiraan 1–3 menit",
        warningLevel = WarningLevel.WARN
    ),
    CVE(
        id = "cve",
        label = "CVE",
        folders = listOf("http/cves"),
        flags = "-insecure -severity medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
        note = "Preset CVE berisi 4943 template. Loading awal lama di HP; gunakan saat perangkat siap dan koneksi stabil.",
        durationHint = "loading lama di HP (4943 template)",
        warningLevel = WarningLevel.YELLOW
    ),
    DEFAULT_LOGIN(
        id = "login",
        label = "Default Login",
        folders = listOf("http/default-logins"),
        flags = "-insecure -severity low,medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
        note = "Preset Default Login memuat folder default-logins tanpa severity info.",
        durationHint = "perkiraan < 1 menit",
        warningLevel = WarningLevel.NONE
    ),
    /**
     * DAST / Fuzzing: mengirim payload SQLi/XSS ke parameter URL/form.
     * -dast di Nuclei hanya menjalankan template bertanda DAST; folder dast
     * disertakan sebagai pendamping http/fuzzing agar template DAST benar-benar
     * dieksekusi. Jika http/fuzzing tidak ada, folder bernama fuzzing/dast dicari.
     */
    DAST(
        id = "dast",
        label = "DAST / Fuzzing (SQLi, XSS)",
        folders = listOf("http/fuzzing"),
        flags = "-dast -insecure -severity low,medium,high,critical -rl 30 -c 10 -timeout 10 -retries 0",
        note = "Mode DAST mengirim payload serangan ke parameter URL/form, lebih lambat dari preset lain, " +
            "dan hanya untuk target yang kamu punya izin mengujinya.",
        durationHint = "lebih lambat (rate limit 30, concurrency 10)",
        warningLevel = WarningLevel.WARN,
        companionFolders = listOf("dast"),
        fallbackFolderNames = listOf("fuzzing", "dast")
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
