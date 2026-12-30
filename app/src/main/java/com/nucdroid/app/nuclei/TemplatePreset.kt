package com.nucdroid.app.nuclei

/**
 * Preset scan yang selalu memakai subfolder template sempit (tidak pernah
 * memakai folder root nuclei-templates). Dengan begitu Nuclei tidak perlu
 * mem-parsing seluruh 14.955 file template sebelum mulai mengirim request.
 */
enum class TemplatePreset(
    val id: String,
    val label: String,
    val folders: List<String>,
    val flags: String,
    val note: String? = null
) {
    QUICK_TEST(
        id = "quick",
        label = "Cepat (Tes)",
        folders = listOf(
            "http/technologies",
            "http/misconfiguration",
            "http/exposures"
        ),
        flags = "-severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10 -retries 0",
        note = null
    ),
    WEB_COMMON(
        id = "web",
        label = "Web Umum",
        folders = listOf(
            "http/technologies",
            "http/misconfiguration",
            "http/exposures",
            "http/vulnerabilities",
            "http/default-logins"
        ),
        flags = "-severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10",
        note = null
    ),
    CVE(
        id = "cve",
        label = "CVE",
        folders = listOf("http/cves"),
        flags = "-severity info,low,medium,high,critical -rl 50 -c 25 -timeout 10",
        note = "Preset CVE hanya memuat folder http/cves. Memuat ribuan template CVE bisa lama di HP."
    );

    companion object {
        fun fromId(id: String?): TemplatePreset? =
            entries.firstOrNull { it.id == id || it.name.equals(id, ignoreCase = true) }
    }
}
