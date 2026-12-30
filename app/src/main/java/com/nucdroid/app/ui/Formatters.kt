package com.nucdroid.app.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatTimestamp(millis: Long): String {
    if (millis <= 0L) return "-"
    return SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("id", "ID")).format(Date(millis))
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
    return "${minutes}m ${seconds}s"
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
