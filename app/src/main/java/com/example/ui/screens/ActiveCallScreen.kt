package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.model.LiveCallUiState
import com.example.model.RiskLevel
import com.example.model.formatDurationMMSS
import com.example.ui.components.FloatingAlertActionsGlassDock
import com.example.ui.components.FloatingListeningGlassCard
import com.example.ui.components.FloatingLiveNoteGlassBubble
import com.example.ui.components.FloatingSpeakerPromptGlassCard
import com.example.ui.components.FloatingVerdictGlassCard
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassPill
import com.example.ui.components.riskColorFor
import com.example.ui.i18n.AmanCopy
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.tr
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

@Composable
fun ActiveCallScreen(
    state: LiveCallUiState,
    familySafeWord: String,
    liveNotesEnabled: Boolean,
    onToggleSpeaker: () -> Unit,
    onEndAndSave: () -> Unit,
    onCallBackSavedNumber: () -> Unit,
    onMinimize: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current

    BackHandler(onBack = onMinimize)

    val activeAccent by animateColorAsState(
        targetValue = riskColorFor(state.riskLevel),
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "active_call_accent"
    )

    var showSecurityQuestionCard by remember { mutableStateOf(false) }
    var questionIdx by remember { mutableIntStateOf(0) }
    var showSafeWordCard by remember { mutableStateOf(false) }
    var revealSafeWordText by remember { mutableStateOf(false) }

    val questions = if (lang == AppLanguage.AR) AmanCopy.securityQuestionsAr else AmanCopy.securityQuestionsEn

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onMinimize, modifier = Modifier.testTag("active_call_minimize_button")) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = tr(lang, "تصغير", "Minimize"),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = state.contactName.ifBlank { tr(lang, "مكالمة نشطة", "Active Call") },
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = formatDurationMMSS(state.elapsedSec),
                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                        color = activeAccent
                    )
                    if (state.isDemo) {
                        Spacer(Modifier.width(8.dp))
                        LiquidGlassPill(accentTint = glass.listening) {
                            Text(
                                text = tr(lang, "وضع تجريبي", "DEMO"),
                                style = MaterialTheme.typography.labelSmall,
                                color = glass.listening,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            LiquidGlassPill(accentTint = activeAccent) {
                Text(
                    text = "${state.chunksProcessed}×5s",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = activeAccent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        // Floating Speakerphone Reminder Card (Real calls)
        if (!state.isDemo) {
            FloatingSpeakerPromptGlassCard(
                isSpeakerOn = state.isSpeakerOn,
                onToggleSpeaker = onToggleSpeaker
            )
        }

        // Friendly non-blocking warning banner
        val banner = if (lang == AppLanguage.AR) state.warningBannerAr else state.warningBannerEn
        AnimatedVisibility(visible = !banner.isNullOrBlank()) {
            LiquidGlassCard(
                cornerRadius = 18.dp,
                accentTint = glass.suspicious,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = glass.suspicious,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = banner.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Floating Call-Analysis Card: 0-20s Calm Listening Pill -> 20s+ Animated Verdict Glass Card
        AnimatedContent(
            targetState = state.verdictRevealed,
            transitionSpec = {
                (fadeIn(spring(stiffness = Spring.StiffnessLow)) + scaleIn(initialScale = 0.94f)) togetherWith
                    fadeOut()
            },
            label = "verdict_reveal_transition"
        ) { revealed ->
            if (!revealed) {
                FloatingListeningGlassCard(
                    elapsedSec = state.elapsedSec,
                    warmupProgress = state.warmupProgress,
                    amplitudes = state.liveAmplitudes,
                    antiSpoofRollingScore = state.antiSpoofRollingScore,
                    antiSpoofThreshold = state.antiSpoofThreshold,
                    antiSpoofIndicatorPercent = state.antiSpoofIndicatorPercent,
                    antiSpoofModelLoaded = state.antiSpoofModelLoaded
                )
            } else {
                FloatingVerdictGlassCard(
                    riskLevel = state.riskLevel,
                    confidencePercent = state.confidencePercent,
                    speakerSimilarityPercent = state.speakerSimilarityPercent,
                    syntheticPercent = state.syntheticPercent,
                    aiAnalyzing = state.aiAnalyzing,
                    scamPercent = state.scamPercent,
                    reasons = if (lang == AppLanguage.AR) state.reasonsAr else state.reasonsEn,
                    amplitudes = state.liveAmplitudes,
                    antiSpoofRollingScore = state.antiSpoofRollingScore,
                    antiSpoofThreshold = state.antiSpoofThreshold,
                    antiSpoofIndicatorPercent = state.antiSpoofIndicatorPercent,
                    antiSpoofModelLoaded = state.antiSpoofModelLoaded
                )
            }
        }

        // Floating Alert Actions Glass Dock (Suspicious / Danger)
        AnimatedVisibility(
            visible = state.verdictRevealed &&
                (state.riskLevel == RiskLevel.SUSPICIOUS || state.riskLevel == RiskLevel.DANGER)
        ) {
            FloatingAlertActionsGlassDock(
                accentColor = activeAccent,
                isDemo = state.isDemo,
                phoneNumber = state.phoneNumber,
                familySafeWord = familySafeWord,
                currentSecurityQuestion = questions[questionIdx],
                showSecurityQuestion = showSecurityQuestionCard,
                showSafeWord = showSafeWordCard,
                revealSafeWordText = revealSafeWordText,
                onToggleSecurityQuestion = {
                    showSecurityQuestionCard = !showSecurityQuestionCard
                    showSafeWordCard = false
                },
                onNextSecurityQuestion = { questionIdx = (questionIdx + 1) % questions.size },
                onToggleSafeWord = {
                    showSafeWordCard = !showSafeWordCard
                    showSecurityQuestionCard = false
                },
                onToggleRevealSafeWord = { revealSafeWordText = !revealSafeWordText },
                onCallBackSavedNumber = onCallBackSavedNumber
            )
        }

        // Live Notes Feed (Floating Smoked Glass Bubbles)
        if (liveNotesEnabled) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = tr(lang, "ملاحظات مباشرة", "Live Notes"),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )

                if (state.notes.isEmpty()) {
                    LiquidGlassCard(cornerRadius = 18.dp, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = tr(
                                lang,
                                "لا توجد ملاحظات لافتة حتى الآن — يستمر أمان في المتابعة بهدوء.",
                                "No notable cues yet — Aman continues monitoring calmly."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.subtleText,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    state.notes.reversed().forEach { note ->
                        FloatingLiveNoteGlassBubble(note = note)
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // End Protection & Save Summary Button
        Button(
            onClick = onEndAndSave,
            colors = ButtonDefaults.buttonColors(
                containerColor = glass.danger,
                contentColor = Color.White
            ),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("end_call_protection_button")
        ) {
            Icon(Icons.Filled.CallEnd, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text(
                text = tr(lang, "إنهاء الحماية وحفظ الملخص في الأخيرة", "End Analysis & Save Summary"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
