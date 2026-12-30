package com.nucdroid.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nucdroid.app.nuclei.DastCrawler
import com.nucdroid.app.nuclei.ScanPhase
import com.nucdroid.app.nuclei.ScanState
import com.nucdroid.app.ui.formatDurationPrecise
import com.nucdroid.app.ui.zeroFindingsExplanation
import com.nucdroid.app.ui.theme.CriticalRed
import com.nucdroid.app.ui.theme.HighOrange
import com.nucdroid.app.ui.theme.LowBlue
import com.nucdroid.app.ui.theme.MediumYellow
import com.nucdroid.app.ui.theme.NeonGreen
import com.nucdroid.app.ui.theme.NeonTeal
import com.nucdroid.app.ui.theme.TextMuted
import com.nucdroid.app.ui.theme.TextPrimary
import com.nucdroid.app.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val STATUS_PHRASES = listOf(
    "Memuat template...",
    "Menghubungi target...",
    "Mengirim request...",
    "Menganalisis response...",
    "Mencocokkan pola kerentanan...",
    "Hampir selesai..."
)

private data class Blip(val angleDeg: Float, val radiusFactor: Float, val phase: Float)

/**
 * Kartu animasi status scan. Semua animasi (radar, teks berputar, counter)
 * tinggal di composable ini supaya frame animasi tidak me-recompose layar Home.
 */
@Composable
fun ScanAnimationCard(
    scan: ScanState,
    animationsEnabled: Boolean,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (scan.phase == ScanPhase.IDLE) return

    val zeroFindings = isZeroFindingsScan(scan)
    val accent = when {
        scan.running -> NeonGreen
        scan.isTest && scan.testSucceeded == true -> NeonGreen
        scan.phase == ScanPhase.FAILED || (scan.isTest && scan.testSucceeded == false) -> CriticalRed
        scan.phase == ScanPhase.CANCELLED -> HighOrange
        scan.warning != null -> MediumYellow
        zeroFindings -> LowBlue
        scan.phase == ScanPhase.COMPLETED && scan.findingCount > 0 -> HighOrange
        else -> NeonGreen
    }

    NeonCard(modifier = modifier, borderColor = accent.copy(alpha = 0.55f)) {
        if (scan.running) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadarView(
                    animated = animationsEnabled,
                    modifier = Modifier.size(92.dp)
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    RotatingStatus(scan = scan, animated = animationsEnabled)
                    Spacer(Modifier.height(9.dp))
                    NeonProgressBar(percent = -1)
                    Spacer(Modifier.height(9.dp))
                    LiveCounters(scan = scan)
                }
            }
            Spacer(Modifier.height(12.dp))
            NeonOutlineButton(
                text = "BATALKAN SCAN",
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth(),
                tint = CriticalRed,
                icon = Icons.Default.Close
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ResultBadge(
                    scan = scan,
                    animated = animationsEnabled,
                    modifier = Modifier.size(72.dp)
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = resultTitle(scan),
                        style = MaterialTheme.typography.titleMedium,
                        color = accent,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = resultSubtitle(scan),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        lineHeight = 17.sp
                    )
                }
            }
        }
    }
}

/** Scan selesai normal tanpa temuan dan tanpa error request: bukan bukti target aman. */
private fun isZeroFindingsScan(scan: ScanState): Boolean =
    !scan.isTest && scan.phase == ScanPhase.COMPLETED && scan.findingCount == 0 && scan.warning == null

private fun resultTitle(scan: ScanState): String {
    return when {
        scan.isTest && scan.testSucceeded == true -> "TES BERHASIL"
        scan.isTest && scan.testSucceeded == false -> "TES GAGAL"
        scan.phase == ScanPhase.FAILED -> "PEMINDAIAN GAGAL"
        scan.phase == ScanPhase.CANCELLED -> "PEMINDAIAN DIBATALKAN"
        scan.warning == DastCrawler.FUZZING_NOT_RUNNING_MESSAGE ->
            "0 TEMUAN — FUZZING TIDAK BERJALAN"
        scan.warning != null -> "0 TEMUAN, ADA ERROR REQUEST"
        scan.findingCount > 0 -> "PEMINDAIAN SELESAI"
        else -> "0 TEMUAN — BUKAN BERARTI AMAN"
    }
}

private fun resultSubtitle(scan: ScanState): String {
    val base = when {
        scan.isTest && scan.testSucceeded == true ->
            "Nuclei, DNS, internet, dan parser normal. ${scan.findingCount} temuan tersimpan."
        scan.isTest && scan.testSucceeded == false ->
            scan.error ?: "Cek terminal untuk error asli dari Nuclei."
        scan.phase == ScanPhase.FAILED ->
            scan.error ?: "Nuclei keluar dengan kode ${scan.exitCode ?: "?"}."
        scan.phase == ScanPhase.CANCELLED ->
            "Dihentikan oleh pengguna. ${scan.findingCount} temuan tersimpan."
        scan.warning != null -> scan.warning
        isZeroFindingsScan(scan) -> zeroFindingsExplanation(scan.presetId)
        else -> "${scan.findingCount} temuan  •  exit ${scan.exitCode ?: "?"}  •  ${scan.jsonCount} JSON"
    }
    return buildString {
        append(base)
        if (scan.executedTemplates != null) {
            append("\nTemplate dieksekusi: ${scan.executedTemplates}")
        }
        if (scan.httpConnections != null) {
            append("\nHTTP connections: ${scan.httpConnections}")
        }
        append("\nDurasi Nuclei: ${formatDurationPrecise(scan.nucleiDurationMs)}")
        append("  •  Durasi total aplikasi: ${formatDurationPrecise(appDurationMs(scan))}")
    }
}

private fun appDurationMs(scan: ScanState): Long? {
    val finished = scan.finishedAt ?: return null
    if (scan.startedAt <= 0L || finished < scan.startedAt) return null
    return finished - scan.startedAt
}

@Composable
private fun RadarView(
    animated: Boolean,
    modifier: Modifier = Modifier
) {
    val blips = remember {
        val random = Random(20261230)
        List(7) {
            Blip(
                angleDeg = random.nextFloat() * 360f,
                radiusFactor = 0.32f + random.nextFloat() * 0.52f,
                phase = random.nextFloat()
            )
        }
    }

    val rotation = if (animated) {
        val transition = rememberInfiniteTransition(label = "radar-rotation")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing)),
            label = "radar-angle"
        )
        value
    } else {
        45f
    }

    val blink = if (animated) {
        val transition = rememberInfiniteTransition(label = "radar-blink")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing)),
            label = "radar-blink-value"
        )
        value
    } else {
        0.5f
    }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension / 2f - 2.dp.toPx()

        drawCircle(NeonGreen.copy(alpha = 0.05f), radius = radius, center = center)
        listOf(0.34f, 0.62f, 0.92f).forEach { factor ->
            drawCircle(
                color = NeonGreen.copy(alpha = 0.20f),
                radius = radius * factor,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )
        }

        drawLine(
            color = NeonGreen.copy(alpha = 0.10f),
            start = Offset(center.x - radius, center.y),
            end = Offset(center.x + radius, center.y),
            strokeWidth = 1.dp.toPx()
        )
        drawLine(
            color = NeonGreen.copy(alpha = 0.10f),
            start = Offset(center.x, center.y - radius),
            end = Offset(center.x, center.y + radius),
            strokeWidth = 1.dp.toPx()
        )

        rotate(degrees = rotation, pivot = center) {
            val sweep = Brush.sweepGradient(
                colors = listOf(
                    NeonGreen.copy(alpha = 0f),
                    NeonGreen.copy(alpha = 0.06f),
                    NeonGreen.copy(alpha = 0.42f),
                    NeonGreen.copy(alpha = 0.75f)
                ),
                center = center
            )
            drawCircle(brush = sweep, radius = radius, center = center)
            drawLine(
                color = NeonGreen,
                start = center,
                end = Offset(center.x + radius, center.y),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        blips.forEach { blip ->
            val angleRad = Math.toRadians(blip.angleDeg.toDouble())
            val position = Offset(
                x = center.x + cos(angleRad).toFloat() * radius * blip.radiusFactor,
                y = center.y + sin(angleRad).toFloat() * radius * blip.radiusFactor
            )
            val wave = if (animated) {
                abs(sin((blink * 2f + blip.phase) * Math.PI.toFloat()))
            } else {
                0.7f
            }
            val alpha = (0.12f + 0.88f * wave).coerceIn(0f, 1f)
            drawCircle(NeonGreen.copy(alpha = alpha * 0.22f), radius = 5.5.dp.toPx(), center = position)
            drawCircle(NeonGreen.copy(alpha = alpha), radius = 2.2.dp.toPx(), center = position)
        }

        drawCircle(NeonGreen, radius = 3.dp.toPx(), center = center)
    }
}

@Composable
private fun RotatingStatus(
    scan: ScanState,
    animated: Boolean
) {
    var index by remember { mutableIntStateOf(0) }
    var findingName by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(scan.running, animated) {
        if (!scan.running || !animated) return@LaunchedEffect
        index = 0
        while (true) {
            delay(2000)
            index = (index + 1) % STATUS_PHRASES.size
        }
    }

    LaunchedEffect(scan.lastFindingAt) {
        val name = scan.lastFindingName
        if (!name.isNullOrBlank()) {
            findingName = name
            delay(2000)
            if (findingName == name) findingName = null
        }
    }

    val text = findingName?.let { "Temuan ditemukan: $it" }
        ?: if (animated) STATUS_PHRASES[index] else "Sedang memindai..."

    val alpha = remember { Animatable(1f) }
    val offsetY = remember { Animatable(0f) }

    LaunchedEffect(text) {
        if (!animated) {
            alpha.snapTo(1f)
            offsetY.snapTo(0f)
            return@LaunchedEffect
        }
        alpha.snapTo(0f)
        offsetY.snapTo(10f)
        alpha.animateTo(1f, tween(320))
        offsetY.animateTo(0f, tween(320))
    }

    Text(
        text = text,
        modifier = Modifier.graphicsLayer {
            this.alpha = alpha.value
            translationY = offsetY.value
        },
        style = MaterialTheme.typography.bodyMedium,
        color = if (findingName != null) NeonGreen else TextPrimary,
        fontWeight = if (findingName != null) FontWeight.Bold else FontWeight.Medium,
        maxLines = 2
    )
}

@Composable
private fun LiveCounters(scan: ScanState) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(scan.running, scan.startedAt) {
        while (scan.running) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    val endTime = if (scan.running) now else (scan.finishedAt ?: now)
    val elapsed = formatElapsed((endTime - scan.startedAt).coerceAtLeast(0L))

    val pulse = remember { Animatable(1f) }
    LaunchedEffect(scan.findingCount) {
        if (scan.findingCount > 0) {
            pulse.snapTo(1.32f)
            pulse.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium))
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        CounterItem(
            label = "WAKTU",
            value = elapsed,
            color = NeonGreen,
            modifier = Modifier.weight(1f)
        )
        CounterItem(
            label = "TEMUAN",
            value = scan.findingCount.toString(),
            color = if (scan.findingCount > 0) NeonGreen else TextMuted,
            modifier = Modifier.weight(1f),
            scale = pulse.value
        )
        CounterItem(
            label = "LOG",
            value = scan.lineCount.toString(),
            color = NeonTeal,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun CounterItem(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier,
    scale: Float = 1f
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            letterSpacing = 0.8.sp
        )
        Text(
            text = value,
            modifier = Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
            },
            style = MaterialTheme.typography.titleMedium,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun ResultBadge(
    scan: ScanState,
    animated: Boolean,
    modifier: Modifier = Modifier
) {
    val kind = when {
        scan.isTest && scan.testSucceeded == true -> ResultKind.SUCCESS
        scan.isTest && scan.testSucceeded == false -> ResultKind.FAILED
        scan.phase == ScanPhase.FAILED -> ResultKind.FAILED
        scan.phase == ScanPhase.CANCELLED -> ResultKind.CANCELLED
        scan.warning != null -> ResultKind.WARNING
        scan.phase == ScanPhase.COMPLETED && scan.findingCount > 0 -> ResultKind.FINDINGS
        scan.phase == ScanPhase.COMPLETED -> ResultKind.INFO
        else -> ResultKind.WARNING
    }
    val color = when (kind) {
        ResultKind.SUCCESS -> NeonGreen
        ResultKind.INFO -> LowBlue
        ResultKind.FINDINGS -> HighOrange
        ResultKind.WARNING -> MediumYellow
        ResultKind.FAILED -> CriticalRed
        ResultKind.CANCELLED -> HighOrange
    }

    var visible by remember(scan.finishedAt, scan.phase) { mutableStateOf(false) }
    LaunchedEffect(scan.finishedAt, scan.phase) { visible = true }

    val scale by animateFloatAsState(
        targetValue = if (!animated || visible) 1f else 0.2f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "result-scale"
    )

    Box(
        modifier = modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
            alpha = if (!animated || visible) 1f else 0f
        },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f - 2.dp.toPx()
            drawCircle(color.copy(alpha = 0.10f), radius = radius, center = center)
            drawCircle(
                color = color.copy(alpha = 0.65f),
                radius = radius,
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )

            val stroke = Stroke(width = size.minDimension * 0.085f, cap = StrokeCap.Round)
            when (kind) {
                ResultKind.SUCCESS -> {
                    val path = Path().apply {
                        moveTo(size.width * 0.28f, size.height * 0.52f)
                        lineTo(size.width * 0.43f, size.height * 0.67f)
                        lineTo(size.width * 0.73f, size.height * 0.35f)
                    }
                    drawPath(path, color, style = stroke)
                }
                ResultKind.INFO -> {
                    drawCircle(
                        color = color,
                        radius = size.minDimension * 0.048f,
                        center = Offset(size.width * 0.5f, size.height * 0.30f)
                    )
                    drawLine(
                        color = color,
                        start = Offset(size.width * 0.5f, size.height * 0.43f),
                        end = Offset(size.width * 0.5f, size.height * 0.72f),
                        strokeWidth = size.minDimension * 0.08f,
                        cap = StrokeCap.Round
                    )
                }
                ResultKind.WARNING, ResultKind.FINDINGS -> {
                    val path = Path().apply {
                        moveTo(size.width * 0.5f, size.height * 0.24f)
                        lineTo(size.width * 0.78f, size.height * 0.73f)
                        lineTo(size.width * 0.22f, size.height * 0.73f)
                        close()
                    }
                    drawPath(path, color, style = stroke)
                    drawLine(
                        color = color,
                        start = Offset(size.width * 0.5f, size.height * 0.42f),
                        end = Offset(size.width * 0.5f, size.height * 0.58f),
                        strokeWidth = size.minDimension * 0.075f,
                        cap = StrokeCap.Round
                    )
                    drawCircle(color, radius = size.minDimension * 0.035f, center = Offset(size.width * 0.5f, size.height * 0.66f))
                }
                ResultKind.FAILED -> {
                    drawLine(
                        color = color,
                        start = Offset(size.width * 0.31f, size.height * 0.31f),
                        end = Offset(size.width * 0.69f, size.height * 0.69f),
                        strokeWidth = size.minDimension * 0.085f,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = color,
                        start = Offset(size.width * 0.69f, size.height * 0.31f),
                        end = Offset(size.width * 0.31f, size.height * 0.69f),
                        strokeWidth = size.minDimension * 0.085f,
                        cap = StrokeCap.Round
                    )
                }
                ResultKind.CANCELLED -> {
                    val left = size.width * 0.34f
                    val top = size.height * 0.34f
                    val right = size.width * 0.66f
                    val bottom = size.height * 0.66f
                    drawLine(color, Offset(left, top), Offset(right, top), strokeWidth = size.minDimension * 0.08f, cap = StrokeCap.Round)
                    drawLine(color, Offset(left, bottom), Offset(right, bottom), strokeWidth = size.minDimension * 0.08f, cap = StrokeCap.Round)
                    drawLine(color, Offset(left, top), Offset(left, bottom), strokeWidth = size.minDimension * 0.08f, cap = StrokeCap.Round)
                    drawLine(color, Offset(right, top), Offset(right, bottom), strokeWidth = size.minDimension * 0.08f, cap = StrokeCap.Round)
                }
            }
        }
    }
}

private enum class ResultKind { SUCCESS, INFO, FINDINGS, WARNING, FAILED, CANCELLED }

private fun formatElapsed(ms: Long): String {
    val totalSeconds = ms / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}
