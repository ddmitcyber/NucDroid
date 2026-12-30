package com.nucdroid.app.ui.theme

import androidx.compose.ui.graphics.Color

val NeonGreen = Color(0xFF39FF14)
val NeonGreenBright = Color(0xFF6BFF4D)
val NeonTeal = Color(0xFF00E5A0)
val BackgroundBlack = Color(0xFF030504)
val BackgroundGreen = Color(0xFF07110A)
val SurfaceDark = Color(0xFF0A120C)
val SurfaceVariantDark = Color(0xFF101C13)
val SurfaceElevated = Color(0xFF142419)
val BorderGreen = Color(0xFF214A2C)
val BorderGreenBright = Color(0xFF2F7A3F)
val TextPrimary = Color(0xFFE9FFEA)
val TextSecondary = Color(0xFFA9C9AF)
val TextMuted = Color(0xFF6F8F76)

val CriticalRed = Color(0xFFFF5252)
val HighOrange = Color(0xFFFFA726)
val MediumYellow = Color(0xFFFFEB3B)
val LowBlue = Color(0xFF40C4FF)
val InfoGray = Color(0xFF9E9E9E)

fun severityColor(severity: String?): Color {
    return when (severity?.lowercase()) {
        "critical" -> CriticalRed
        "high" -> HighOrange
        "medium" -> MediumYellow
        "low" -> LowBlue
        "info" -> InfoGray
        "error" -> CriticalRed
        else -> NeonGreenBright
    }
}

fun riskColor(risk: String?): Color {
    return when (risk?.lowercase()) {
        "high" -> CriticalRed
        "medium" -> HighOrange
        "low" -> LowBlue
        else -> InfoGray
    }
}
