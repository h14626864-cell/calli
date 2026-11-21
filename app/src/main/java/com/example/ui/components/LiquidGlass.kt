package com.example.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.model.RiskLevel
import com.example.ui.theme.DarkBgBase
import com.example.ui.theme.DarkKeySurface
import com.example.ui.theme.LightBgBase
import com.example.ui.theme.LocalLiquidGlass

/**
 * Pure OLED Black native backdrop (dark mode) / clean iOS Porcelain (light mode).
 * Zero sci-fi glowing aurora blobs — only an ultra-restrained top ambient tint when an
 * active call verdict explicitly requires visual attention (Suspicious/Danger).
 */
@Composable
fun LiquidAuroraBackground(
    modifier: Modifier = Modifier,
    accentOverride: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val glass = LocalLiquidGlass.current
    val animatedOverride by animateColorAsState(
        targetValue = accentOverride ?: Color.Transparent,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "ambient_tint"
    )

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(color = if (glass.isDark) DarkBgBase else LightBgBase)

            if (animatedOverride.alpha > 0.01f) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to animatedOverride.copy(alpha = if (glass.isDark) 0.14f else 0.10f),
                            0.35f to animatedOverride.copy(alpha = if (glass.isDark) 0.04f else 0.03f),
                            1.0f to Color.Transparent
                        )
                    )
                )
            }
        }
        content()
    }
}

/**
 * Authentic Apple Liquid Glass surface:
 * - Smoked dark translucent glass (#18181A) with subtle GPU optical blur on API 31+
 * - Crisp 0.65dp hairline specular top rim — ZERO neon glow, ZERO heavy colored borders.
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    accentTint: Color? = null,
    strong: Boolean = false,
    elevation: Dp = 0.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val glass = LocalLiquidGlass.current
    val shape: Shape = RoundedCornerShape(cornerRadius)

    val baseTop = if (glass.isDark) {
        if (strong) Color(0xEB1E1E20) else Color(0xD6161618)
    } else {
        if (strong) Color(0xF5FFFFFF) else Color(0xE0FFFFFF)
    }
    val baseBottom = if (glass.isDark) {
        if (strong) Color(0xF2151517) else Color(0xE0111113)
    } else {
        Color(0xD6F7F7FA)
    }

    val subtleTint = accentTint?.copy(alpha = if (glass.isDark) 0.08f else 0.06f) ?: Color.Transparent

    val borderBrush = Brush.verticalGradient(
        colors = listOf(
            if (glass.isDark) Color.White.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.85f),
            if (glass.isDark) Color.White.copy(alpha = 0.04f) else Color.Black.copy(alpha = 0.06f)
        )
    )

    val clickMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier

    Box(
        modifier = modifier
            .clip(shape)
            .then(clickMod)
    ) {
        // Layer 1: Smoked translucent surface
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Brush.verticalGradient(listOf(baseTop, baseBottom)))
        )

        // Layer 2: Soft internal glass refraction wash (real blur on API 31+, smooth gradient fallback)
        if (subtleTint.alpha > 0f) {
            val tintMod = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier
                    .matchParentSize()
                    .blur(radius = 22.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
                    .background(subtleTint)
            } else {
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(listOf(subtleTint, Color.Transparent))
                    )
            }
            Box(modifier = tintMod)
        }

        // Layer 3: Subtle top glass reflection + razor-thin hairline border
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = if (glass.isDark) 0.05f else 0.35f),
                            0.35f to Color.Transparent
                        )
                    )
                )
                .border(width = 0.65.dp, brush = borderBrush, shape = shape)
        )

        content()
    }
}

@Composable
fun LiquidGlassPill(
    modifier: Modifier = Modifier,
    accentTint: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    LiquidGlassCard(
        modifier = modifier,
        cornerRadius = 999.dp,
        accentTint = accentTint,
        strong = true,
        onClick = onClick,
        content = content
    )
}

/**
 * Native iOS-style circular matte translucent button (used for Keypad & In-Call controls).
 */
@Composable
fun LiquidGlassCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    accentTint: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val glass = LocalLiquidGlass.current
    val fillColor = when {
        accentTint != null -> accentTint.copy(alpha = if (glass.isDark) 0.18f else 0.14f)
        glass.isDark -> DarkKeySurface
        else -> Color(0xFFE5E5EA)
    }
    val borderColor = if (glass.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(fillColor)
            .border(width = 0.6.dp, color = borderColor, shape = CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
fun riskColorFor(level: RiskLevel): Color {
    val glass = LocalLiquidGlass.current
    return when (level) {
        RiskLevel.LISTENING -> glass.listening
        RiskLevel.SAFE -> glass.safe
        RiskLevel.SUSPICIOUS -> glass.suspicious
        RiskLevel.DANGER -> glass.danger
    }
}

/**
 * Subtle, crisp acoustic equalizer bars (clean Apple Voice Memos / Dynamic Island style).
 */
@Composable
fun LiveWaveformVisualizer(
    amplitudes: List<Float>,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (amplitudes.isEmpty()) return@Canvas
        val count = amplitudes.size
        val gap = 3.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2.dp.toPx())
        val centerY = size.height / 2f

        for (i in 0 until count) {
            val amp = amplitudes[i].coerceIn(0.10f, 1f)
            val barH = (size.height * amp).coerceAtLeast(4.dp.toPx())
            val x = i * (barWidth + gap)
            val top = centerY - barH / 2f
            drawRoundRect(
                color = color.copy(alpha = 0.45f + 0.55f * amp),
                topLeft = Offset(x, top),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

/**
 * Clean minimal circular progress ring.
 */
@Composable
fun WarmupProgressRing(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 3.dp,
    centerContent: @Composable BoxScope.() -> Unit = {}
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "warmup_ring"
    )
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize().padding(strokeWidth / 2)) {
            val stroke = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round)
            drawArc(
                color = color.copy(alpha = 0.16f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = stroke
            )
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = 360f * animatedProgress,
                useCenter = false,
                style = stroke
            )
        }
        centerContent()
    }
}
