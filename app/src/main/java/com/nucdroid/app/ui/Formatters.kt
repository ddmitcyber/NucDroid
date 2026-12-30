package com.nucdroid.app.ui

import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import java.util.TimeZone

fun formatTimestamp(millis: Long): String {
    if (millis <= 0L) return "-"
    val sdf = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("id", "ID"))
    sdf.timeZone = TimeZone.getDefault()
    return sdf.format(Date(millis)) + " " + zoneLabel(TimeZone.getDefault())
}

/**
 * Timestamp temuan dari JSON Nuclei (ISO-8601, mis.
 * "2026-12-30T06:17:57.43465109Z") menjadi format manusia sesuai zona waktu HP:
 * "30 Des 2026 • 13:17 WIB".
 */
fun formatFindingTimestamp(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "-"
    val instant = parseIsoInstant(trimmed) ?: return trimmed
    val zone = TimeZone.getDefault()
    val sdf = SimpleDateFormat("dd MMM yyyy • HH:mm", Locale("id", "ID"))
    sdf.timeZone = zone
    return sdf.format(Date(instant.toEpochMilli())) + " " + zoneLabel(zone)
}

private val isoRegex = Regex(
    "^(\\d{4})-(\\d{2})-(\\d{2})[T ](\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d+))?(Z|[+-]\\d{2}:?\\d{2})?$",
    RegexOption.IGNORE_CASE
)

private fun parseIsoInstant(raw: String): java.time.Instant? {
    val match = isoRegex.find(raw) ?: return null
    return runCatching {
        val year = match.groupValues[1].toInt()
        val month = match.groupValues[2].toInt()
        val day = match.groupValues[3].toInt()
        val hour = match.groupValues[4].toInt()
        val minute = match.groupValues[5].toInt()
        val second = match.groupValues[6].toInt()
        val fraction = match.groupValues[7]
        val millis = if (fraction.isEmpty()) 0 else fraction.take(3).padEnd(3, '0').toInt()
        val offsetText = match.groupValues[8]
        val offset = when {
            offsetText.isEmpty() || offsetText.equals("Z", ignoreCase = true) -> ZoneOffset.UTC
            else -> {
                val normalized = if (offsetText.contains(":")) offsetText
                else offsetText.take(3) + ":" + offsetText.drop(3)
                ZoneOffset.of(normalized)
            }
        }
        LocalDateTime.of(year, month, day, hour, minute, second, millis * 1_000_000)
            .toInstant(offset)
    }.getOrNull()
}

private fun zoneLabel(zone: TimeZone): String {
    val offsetHours = zone.getOffset(System.currentTimeMillis()) / 3_600_000
    return when (offsetHours) {
        7 -> "WIB"
        8 -> "WITA"
        9 -> "WIT"
        else -> SimpleDateFormat("zzz", Locale("id", "ID")).apply { timeZone = zone }
            .format(Date())
    }
}

fun formatDuration(start: Long, end: Long?): String {
    if (start <= 0L || end == null || end < start) return "-"
    val totalSeconds = ((end - start) / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return if (minutes > 0) "${minutes}m ${seconds}s" else "${seconds}s"
}

/** Durasi presisi: 0,1s untuk < 60 detik, atau Xm Ys untuk durasi panjang. */
fun formatDurationPrecise(ms: Long?): String {
    if (ms == null || ms < 0L) return "-"
    if (ms < 60_000L) {
        return String.format(Locale("id", "ID"), "%.1f", ms / 1000.0).replace('.', ',') + "s"
    }
    val totalSeconds = ms / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return if (seconds == 0L) "${minutes}m" else "${minutes}m ${seconds}s"
}

fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

fun truncateMiddle(value: String, max: Int = 52): String {
    if (value.length <= max) return value
    val half = (max - 3) / 2
    return value.take(half) + "..." + value.takeLast(half)
}

/**
 * Penjelasan saat scan selesai 0 temuan tanpa error. 0 temuan bukan bukti
 * target aman: preset berbasis template hanya memeriksa kerentanan yang
 * sudah diketahui, bukan fuzzing form/parameter.
 */
fun zeroFindingsExplanation(presetId: String?): String {
    return if (presetId.equals("dast", ignoreCase = true)) {
        "Tidak ada template fuzzing yang cocok di target ini. Ini bukan berarti target aman, " +
            "kerentanan logika aplikasi seperti SQLi/XSS di form tetap bisa ada dan tidak terdeteksi. " +
            "Coba cek manual dengan Burp Suite/ZAP."
    } else {
        "Tidak ada template yang cocok di target ini. Ini bukan berarti target aman, " +
            "kerentanan logika aplikasi seperti SQLi/XSS di form tidak terdeteksi preset ini. " +
            "Coba preset DAST."
    }
}
