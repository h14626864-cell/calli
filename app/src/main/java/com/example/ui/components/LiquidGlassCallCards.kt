package com.example.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AppLanguage
import com.example.model.LiveNote
import com.example.model.RiskLevel
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.tr
import com.example.ui.screens.verdictLabel
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

/**
 * Refined iOS Live-Activity / Liquid Glass floating card for call analysis.
 * Restrained smoked dark glass with subtle optical blur (API 31+) and crisp 0.7dp hairline rim.
 * Zero neon glow, zero pulsing sci-fi borders.
 */
@Composable
fun FloatingLiquidCallCard(
    accentColor: Color,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    animatedShimmer: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val glass = LocalLiquidGlass.current
    val shape = RoundedCornerShape(cornerRadius)
    val animatedAccent by animateColorAsState(
        targetValue = accentColor,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "call_card_accent"
    )
    val clickMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier

    Box(
        modifier = modifier
            .clip(shape)
            .then(clickMod)
    ) {
        // Smoked dark glass base
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colors = if (glass.isDark) {
                            listOf(Color(0xE61C1C1F), Color(0xF0131315))
                        } else {
                            listOf(Color(0xF0FFFFFF), Color(0xE0F4F4F8))
                        }
                    )
                )
        )

        // Subtle blurred semantic frost layer (API 31+ real blur; clean gradient below API 31)
        val tintAlpha = if (glass.isDark) 0.09f else 0.06f
        val blurLayer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Modifier
                .matchParentSize()
                .blur(radius = 24.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(animatedAccent.copy(alpha = tintAlpha), Color.Transparent)
                    )
                )
        } else {
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(animatedAccent.copy(alpha = tintAlpha), Color.Transparent)
                    )
                )
        }
        Box(modifier = blurLayer)

        // Hairline glass edge
        Box(
            modifier = Modifier
                .matchParentSize()
                .border(
                    width = 0.7.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            if (glass.isDark) Color.White.copy(alpha = 0.14f) else Color.White,
                            if (glass.isDark) Color.White.copy(alpha = 0.04f) else Color.Black.copy(alpha = 0.06f)
                        )
                    ),
                    shape = shape
                )
        )

        content()
    }
}

/**
 * Quiet, compact speakerphone reminder banner. Stays understated when speaker is already ON.
 */
@Composable
fun FloatingSpeakerPromptGlassCard(
    isSpeakerOn: Boolean,
    onToggleSpeaker: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current

    if (isSpeakerOn) return // Clean native experience: disappear once speaker is turned on

    FloatingLiquidCallCard(
        accentColor = Color.White,
        cornerRadius = 18.dp,
        onClick = onToggleSpeaker,
        modifier = modifier
            .fillMaxWidth()
            .testTag("speaker_reminder_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = tr(lang, "شغّل مكبر الصوت ليسمع أمان المتصل", "Turn on speaker so Aman hears the caller"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White)
                    .clickable(onClick = onToggleSpeaker)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
                    .testTag("toggle_speaker_button")
            ) {
                Text(
                    text = tr(lang, "تشغيل", "On"),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.Black
                )
            }
        }
    }
}

/**
 * Sleek Dynamic-Island-inspired 0–20s listening card (compact, calm, zero radar-ring clutter).
 */
@Composable
fun FloatingListeningGlassCard(
    elapsedSec: Int,
    warmupProgress: Float,
    amplitudes: List<Float>,
    antiSpoofRollingScore: Float? = null,
    antiSpoofThreshold: Float? = null,
    antiSpoofIndicatorPercent: Int? = null,
    antiSpoofModelLoaded: Boolean = false,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current

    FloatingLiquidCallCard(
        accentColor = Color.White,
        cornerRadius = 22.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("calm_listening_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    WarmupProgressRing(
                        progress = warmupProgress,
                        color = MaterialTheme.colorScheme.onSurface,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Text(
                            text = "${(20 - elapsedSec).coerceAtLeast(0)}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = tr(lang, "أمان يستمع بهدوء", "Aman is listening"),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = tr(lang, "التقييم الأول خلال ثوانٍ", "Initial assessment in seconds"),
                            style = MaterialTheme.typography.labelSmall,
                            color = glass.subtleText
                        )
                    }
                }

                LiveWaveformVisualizer(
                    amplitudes = amplitudes.takeLast(12),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    modifier = Modifier
                        .width(68.dp)
                        .height(24.dp)
                )
            }

            DetectorCalibrationSmallLine(
                lang = lang,
                rollingScore = antiSpoofRollingScore,
                threshold = antiSpoofThreshold,
                indicatorPercent = antiSpoofIndicatorPercent,
                modelLoaded = antiSpoofModelLoaded
            )
        }
    }
}

/**
 * Clean, calm, native-grade live verdict card (Safe / Suspicious / Danger).
 */
@Composable
fun FloatingVerdictGlassCard(
    riskLevel: RiskLevel,
    confidencePercent: Int,
    speakerSimilarityPercent: Int?,
    syntheticPercent: Int,
    scamPercent: Int,
    aiAnalyzing: Boolean = false,
    reasons: List<String>,
    amplitudes: List<Float>,
    antiSpoofRollingScore: Float? = null,
    antiSpoofThreshold: Float? = null,
    antiSpoofIndicatorPercent: Int? = null,
    antiSpoofModelLoaded: Boolean = false,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current
    val accent by animateColorAsState(
        targetValue = riskColorFor(riskLevel),
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "verdict_card_color"
    )
    val animatedConfidence by animateIntAsState(
        targetValue = confidencePercent,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "verdict_confidence_int"
    )

    FloatingLiquidCallCard(
        accentColor = accent,
        cornerRadius = 24.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_verdict_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = when (riskLevel) {
                            RiskLevel.DANGER -> Icons.Filled.Error
                            RiskLevel.SUSPICIOUS -> Icons.Filled.Warning
                            else -> Icons.Filled.CheckCircle
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = verdictLabel(lang, riskLevel),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = accent
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "$animatedConfidence%",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = glass.subtleText
                            )
                        }
                        Text(
                            text = tr(lang, "مؤشر احتمالي مباشر", "Live probabilistic indicator"),
                            style = MaterialTheme.typography.labelSmall,
                            color = glass.subtleText
                        )
                    }
                }

                LiveWaveformVisualizer(
                    amplitudes = amplitudes.takeLast(10),
                    color = accent,
                    modifier = Modifier
                        .width(56.dp)
                        .height(22.dp)
                )
            }

            if (reasons.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    reasons.forEach { reason ->
                        Text(
                            text = "• $reason",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f)
                        )
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = if (glass.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
            )

            // Clean inline telemetry strip (no nested boxes inside boxes)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                InlineStatItem(
                    label = tr(lang, "مؤشر التطابق", "Match indicator"),
                    value = speakerSimilarityPercent?.let { "$it%" } ?: "—",
                    modifier = Modifier.weight(1f)
                )
                InlineStatItem(
                    label = tr(lang, "مؤشر اصطناعي", "Synthetic indicator"),
                    value = if (aiAnalyzing) tr(lang, "بيتحلل...", "Analyzing...") else "$syntheticPercent%",
                    modifier = Modifier.weight(1f)
                )
                InlineStatItem(
                    label = tr(lang, "مؤشر احتيال", "Scam indicator"),
                    value = "$scamPercent%",
                    modifier = Modifier.weight(1f)
                )
            }

            DetectorCalibrationSmallLine(
                lang = lang,
                rollingScore = antiSpoofRollingScore,
                threshold = antiSpoofThreshold,
                indicatorPercent = antiSpoofIndicatorPercent,
                modelLoaded = antiSpoofModelLoaded
            )
        }
    }
}

@Composable
private fun DetectorCalibrationSmallLine(
    lang: AppLanguage,
    rollingScore: Float?,
    threshold: Float?,
    indicatorPercent: Int?,
    modelLoaded: Boolean
) {
    val glass = LocalLiquidGlass.current
    val lineText = if (threshold == null) {
        val scoreSuffix = rollingScore?.let { " (${String.format(java.util.Locale.US, "%.2f", it)})" }.orEmpty()
        tr(
            lang,
            "مؤشر الكاشف: غير مُعاير$scoreSuffix",
            "Detector indicator: not calibrated$scoreSuffix"
        )
    } else if (!modelLoaded) {
        tr(
            lang,
            "مؤشر الكاشف: مُعاير (${String.format(java.util.Locale.US, "%.2f", threshold)}) • النموذج غير محمّل",
            "Detector indicator: calibrated (${String.format(java.util.Locale.US, "%.2f", threshold)}) • model not loaded"
        )
    } else if (rollingScore != null) {
        val pctPart = indicatorPercent?.let { " • $it%" }.orEmpty()
        tr(
            lang,
            "مؤشر الكاشف: ${String.format(java.util.Locale.US, "%.2f", rollingScore)} (الحد ${String.format(java.util.Locale.US, "%.2f", threshold)}$pctPart)",
            "Detector indicator: ${String.format(java.util.Locale.US, "%.2f", rollingScore)} (thr ${String.format(java.util.Locale.US, "%.2f", threshold)}$pctPart)"
        )
    } else {
        tr(
            lang,
            "مؤشر الكاشف: مُعاير (الحد ${String.format(java.util.Locale.US, "%.2f", threshold)})",
            "Detector indicator: calibrated (thr ${String.format(java.util.Locale.US, "%.2f", threshold)})"
        )
    }

    Text(
        text = lineText,
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp
        ),
        color = glass.subtleText,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("call_detector_indicator_line")
    )
}

@Composable
private fun InlineStatItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val glass = LocalLiquidGlass.current
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = glass.subtleText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Clean verification actions bar shown only when call risk is Suspicious or Danger.
 */
@Composable
fun FloatingAlertActionsGlassDock(
    accentColor: Color,
    isDemo: Boolean,
    phoneNumber: String,
    familySafeWord: String,
    currentSecurityQuestion: String,
    showSecurityQuestion: Boolean,
    showSafeWord: Boolean,
    revealSafeWordText: Boolean,
    onToggleSecurityQuestion: () -> Unit,
    onNextSecurityQuestion: () -> Unit,
    onToggleSafeWord: () -> Unit,
    onToggleRevealSafeWord: () -> Unit,
    onCallBackSavedNumber: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FloatingLiquidCallCard(
                accentColor = accentColor,
                cornerRadius = 16.dp,
                onClick = onToggleSecurityQuestion,
                modifier = Modifier
                    .weight(1f)
                    .testTag("action_security_question_button")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp, horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Filled.HelpOutline, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tr(lang, "سؤال أمان", "Security Q"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            FloatingLiquidCallCard(
                accentColor = Color.White,
                cornerRadius = 16.dp,
                onClick = onToggleSafeWord,
                modifier = Modifier
                    .weight(1f)
                    .testTag("action_safe_word_button")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp, horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tr(lang, "كلمة الأمان", "Safe Word"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        AnimatedVisibility(visible = showSecurityQuestion) {
            FloatingLiquidCallCard(
                accentColor = accentColor,
                cornerRadius = 18.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "«$currentSecurityQuestion»",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onNextSecurityQuestion, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = tr(lang, "سؤال آخر", "Next question"),
                            tint = glass.subtleText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        AnimatedVisibility(visible = showSafeWord) {
            FloatingLiquidCallCard(
                accentColor = Color.White,
                cornerRadius = 18.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when {
                            familySafeWord.isBlank() -> tr(lang, "لم تُعيّن كلمة أمان في الإعدادات", "No safe word set in Settings")
                            revealSafeWordText -> familySafeWord
                            else -> "••••••••"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(onClick = onToggleRevealSafeWord)
                    )
                    if (familySafeWord.isNotBlank()) {
                        IconButton(onClick = onToggleRevealSafeWord, modifier = Modifier.size(34.dp)) {
                            Icon(
                                imageVector = if (revealSafeWordText) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = tr(lang, "إظهار أو إخفاء", "Toggle visibility"),
                                tint = glass.subtleText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        if (!isDemo && phoneNumber.isNotBlank()) {
            FloatingLiquidCallCard(
                accentColor = glass.safe,
                cornerRadius = 16.dp,
                onClick = onCallBackSavedNumber,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("action_call_back_saved_button")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp, horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Filled.Call, contentDescription = null, tint = glass.safe, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(lang, "عاود الاتصال بالرقم المحفوظ", "Call Back on Saved Number"),
                        style = MaterialTheme.typography.labelLarge,
                        color = glass.safe
                    )
                }
            }
        }
    }
}

/**
 * Clean understated timeline note row.
 */
@Composable
fun FloatingLiveNoteGlassBubble(
    note: LiveNote,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current
    val isElevated = note.severity == RiskLevel.DANGER || note.severity == RiskLevel.SUSPICIOUS
    val accent = if (isElevated) riskColorFor(note.severity) else glass.subtleText

    LiquidGlassCard(
        cornerRadius = 14.dp,
        accentTint = if (isElevated) accent else null,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = note.formattedTimestamp(),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                color = glass.subtleText
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (lang == AppLanguage.AR) note.textAr else note.textEn,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * Compact return-to-active-call pill on Keypad (iOS green/amber/red status bar feel).
 */
@Composable
fun FloatingMiniCallStatusPill(
    riskLevel: RiskLevel,
    amplitudes: List<Float>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val accent = riskColorFor(riskLevel)

    LiquidGlassPill(
        accentTint = accent,
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .testTag("return_active_call_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = tr(lang, "مكالمة نشطة • اضغط للعودة", "Active Call • Tap to return"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            LiveWaveformVisualizer(
                amplitudes = amplitudes.takeLast(7),
                color = accent,
                modifier = Modifier
                    .width(38.dp)
                    .height(16.dp)
            )
        }
    }
}
