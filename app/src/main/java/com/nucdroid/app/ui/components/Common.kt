package com.nucdroid.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nucdroid.app.nuclei.ScanState
import com.nucdroid.app.nuclei.TerminalLine
import com.nucdroid.app.ui.theme.BackgroundBlack
import com.nucdroid.app.ui.theme.BorderGreen
import com.nucdroid.app.ui.theme.CriticalRed
import com.nucdroid.app.ui.theme.NeonGreen
import com.nucdroid.app.ui.theme.NeonGreenBright
import com.nucdroid.app.ui.theme.SurfaceDark
import com.nucdroid.app.ui.theme.SurfaceElevated
import com.nucdroid.app.ui.theme.SurfaceVariantDark
import com.nucdroid.app.ui.theme.TextMuted
import com.nucdroid.app.ui.theme.TextPrimary
import com.nucdroid.app.ui.theme.TextSecondary
import com.nucdroid.app.ui.theme.riskColor
import com.nucdroid.app.ui.theme.severityColor
import kotlinx.coroutines.delay

@Composable
fun ScreenHeader(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )
    }
}

@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text.uppercase(),
        modifier = modifier.padding(top = 4.dp, bottom = 6.dp),
        style = MaterialTheme.typography.labelMedium,
        color = NeonGreen,
        letterSpacing = 1.2.sp
    )
}

@Composable
fun NeonCard(
    modifier: Modifier = Modifier,
    background: Color = SurfaceVariantDark,
    borderColor: Color = BorderGreen,
    padding: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(background)
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .padding(padding),
        content = content
    )
}

@Composable
fun NeonButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(50.dp),
        enabled = enabled && !loading,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = NeonGreen,
            contentColor = Color(0xFF001A00),
            disabledContainerColor = NeonGreen.copy(alpha = 0.22f),
            disabledContentColor = Color(0xFF001A00).copy(alpha = 0.55f)
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = Color(0xFF001A00),
                strokeWidth = 2.dp
            )
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        if (loading || icon != null) Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun NeonOutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null,
    tint: Color = NeonGreen
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(46.dp),
        enabled = enabled && !loading,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (enabled) tint.copy(alpha = 0.7f) else BorderGreen),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = tint,
            disabledContentColor = TextMuted
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = tint,
                strokeWidth = 2.dp
            )
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
        }
        if (loading || icon != null) Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun StatusBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    showDot: Boolean = true
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(color)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = text.uppercase(),
                color = color,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun SeverityBadge(severity: String, modifier: Modifier = Modifier) {
    val color = severityColor(severity)
    StatusBadge(
        text = severity.ifBlank { "info" },
        color = color,
        modifier = modifier,
        showDot = true
    )
}

@Composable
fun RiskBadge(risk: String, modifier: Modifier = Modifier) {
    val normalized = risk.lowercase().ifBlank { "low" }
    StatusBadge(
        text = "Risiko: $normalized",
        color = riskColor(normalized),
        modifier = modifier,
        showDot = false
    )
}

@Composable
fun MessageBanner(
    text: String,
    isError: Boolean,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null
) {
    val color = if (isError) CriticalRed else NeonGreen
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = if (isError) Icons.Default.Warning else Icons.Default.Warning,
                contentDescription = null,
                tint = color,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(17.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                color = if (isError) Color(0xFFFFB4AB) else TextPrimary,
                style = MaterialTheme.typography.bodyMedium
            )
            if (onDismiss != null) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Tutup",
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(NeonGreen.copy(alpha = 0.08f))
                .border(1.dp, BorderGreen, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = NeonGreen,
                modifier = Modifier.size(34.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun PromptChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = NeonGreen.copy(alpha = 0.07f),
        border = BorderStroke(1.dp, BorderGreen),
        onClick = onClick
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelMedium,
            color = NeonGreenBright,
            maxLines = 1
        )
    }
}

@Composable
fun NeonProgressBar(
    percent: Int,
    modifier: Modifier = Modifier
) {
    if (percent in 0..100) {
        LinearProgressIndicator(
            progress = { percent.coerceIn(0, 100) / 100f },
            modifier = modifier.fillMaxWidth().height(5.dp),
            color = NeonGreen,
            trackColor = BorderGreen
        )
    } else {
        LinearProgressIndicator(
            modifier = modifier.fillMaxWidth().height(5.dp),
            color = NeonGreen,
            trackColor = BorderGreen
        )
    }
}

@Composable
fun neonTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    disabledTextColor = TextMuted,
    focusedContainerColor = Color(0xFF07100A),
    unfocusedContainerColor = Color(0xFF07100A),
    disabledContainerColor = Color(0xFF07100A),
    focusedBorderColor = NeonGreen,
    unfocusedBorderColor = BorderGreen,
    disabledBorderColor = BorderGreen,
    cursorColor = NeonGreen,
    focusedLabelColor = NeonGreen,
    unfocusedLabelColor = TextSecondary,
    focusedPlaceholderColor = TextMuted,
    unfocusedPlaceholderColor = TextMuted,
    focusedLeadingIconColor = NeonGreen,
    unfocusedLeadingIconColor = TextSecondary,
    focusedTrailingIconColor = NeonGreen,
    unfocusedTrailingIconColor = TextSecondary
)

@Composable
fun TerminalView(
    lines: List<TerminalLine>,
    running: Boolean,
    modifier: Modifier = Modifier,
    animationsEnabled: Boolean = true
) {
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size, running) {
        if (lines.isNotEmpty()) {
            val target = if (running && animationsEnabled) lines.size else lines.lastIndex
            listState.scrollToItem(target)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(BackgroundBlack)
            .border(1.dp, BorderGreen, RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceDark)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (running) NeonGreen else TextMuted)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "TERMINAL",
                style = MaterialTheme.typography.labelMedium,
                color = NeonGreen,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
            Spacer(Modifier.weight(1f))
            if (running) {
                Text(
                    text = "● LIVE",
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonGreen,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = "${lines.size} baris",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
        }
        HorizontalDivider(color = BorderGreen)
        if (lines.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (running) "Menunggu output nuclei..." else "Terminal menunggu perintah scan.",
                    color = TextMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(items = lines, key = { _, item -> item.id }) { index, line ->
                    val color = when {
                        line.isError -> CriticalRed
                        line.severity != null -> severityColor(line.severity)
                        else -> NeonGreenBright
                    }
                    if (index == lines.lastIndex && running && animationsEnabled) {
                        TypewriterLine(line = line, color = color)
                    } else {
                        Text(
                            text = line.text,
                            color = color,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
                if (running && animationsEnabled) {
                    item(key = "terminal-cursor") {
                        BlinkingCursor()
                    }
                }
            }
        }
    }
}

@Composable
private fun TypewriterLine(
    line: TerminalLine,
    color: Color
) {
    var visibleChars by remember(line.id) { mutableIntStateOf(0) }
    LaunchedEffect(line.id) {
        val total = line.text.length
        val trimmed = line.text.trimStart()
        // Baris JSON dan log panjang langsung tampil tanpa typewriter.
        if (total > 160 || trimmed.startsWith("{")) {
            visibleChars = total
            return@LaunchedEffect
        }
        visibleChars = 0
        // Dibatasi maksimal 300ms per baris agar animasi tidak menahan pembaruan status.
        val durationMs = (total * 4).coerceIn(60, 300)
        val stepDelay = (durationMs / total.coerceAtLeast(1)).coerceAtLeast(1).toLong()
        for (index in 1..total) {
            visibleChars = index
            delay(stepDelay)
        }
    }
    Text(
        text = line.text.take(visibleChars),
        color = color,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 15.sp
    )
}

@Composable
private fun BlinkingCursor() {
    val transition = rememberInfiniteTransition(label = "terminal-cursor")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.1f,
        animationSpec = infiniteRepeatable(
            animation = tween(480),
            repeatMode = RepeatMode.Reverse
        ),
        label = "terminal-cursor-alpha"
    )
    Text(
        text = "▋",
        color = NeonGreen.copy(alpha = alpha),
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 14.sp
    )
}

@Composable
fun SmallActionChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    dimmed: Boolean = false
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) NeonGreen else SurfaceElevated,
        border = BorderStroke(1.dp, if (selected) NeonGreen else BorderGreen),
        onClick = onClick
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelSmall,
            color = when {
                selected -> Color(0xFF001A00)
                dimmed -> TextMuted.copy(alpha = 0.55f)
                else -> TextSecondary
            },
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun CommandActionRow(
    scan: ScanState,
    canRun: Boolean,
    onRun: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        NeonButton(
            text = "RUN",
            onClick = onRun,
            modifier = Modifier.weight(1f),
            enabled = canRun && !scan.running,
            icon = Icons.Default.PlayArrow
        )
        NeonOutlineButton(
            text = "STOP",
            onClick = onStop,
            modifier = Modifier.weight(1f),
            enabled = scan.running,
            icon = Icons.Default.Stop,
            tint = CriticalRed
        )
    }
}

@Composable
fun ClickableCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SurfaceVariantDark)
            .border(1.dp, BorderGreen, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        content = content
    )
}
