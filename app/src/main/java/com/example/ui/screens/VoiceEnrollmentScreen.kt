package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassPill
import com.example.ui.components.LiveWaveformVisualizer
import com.example.ui.components.WarmupProgressRing
import com.example.ui.i18n.AmanCopy
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.tr
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import com.example.viewmodel.EnrollmentUiState

@Composable
fun VoiceEnrollmentScreen(
    state: EnrollmentUiState,
    onStartRecording: () -> Unit,
    onFinishEarly: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current

    BackHandler(onBack = onBack)

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartRecording()
    }

    val sentences = if (lang == AppLanguage.AR) AmanCopy.enrollmentSentencesAr else AmanCopy.enrollmentSentencesEn
    val currentSentenceIdx = ((state.elapsedSec / 10).coerceIn(0, sentences.lastIndex))

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 12.dp, bottom = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("enrollment_back_button")) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = tr(lang, "رجوع", "Back"),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(Modifier.width(8.dp))
            Column {
                Text(
                    text = tr(lang, "تسجيل البصمة الصوتية", "Voiceprint Enrollment"),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = state.contact?.displayName.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.listening
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Progress ring & waveform card
        LiquidGlassCard(
            cornerRadius = 28.dp,
            accentTint = when {
                state.savedSuccess -> glass.safe
                state.isRecording -> glass.listening
                else -> null
            },
            strong = true,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                WarmupProgressRing(
                    progress = (state.elapsedSec / state.targetSec.toFloat()).coerceIn(0f, 1f),
                    color = if (state.savedSuccess) glass.safe else glass.listening,
                    strokeWidth = 6.dp,
                    modifier = Modifier.size(134.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (state.isProcessing) {
                            CircularProgressIndicator(
                                color = glass.listening,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(34.dp)
                            )
                        } else if (state.savedSuccess) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = glass.safe,
                                modifier = Modifier.size(44.dp)
                            )
                        } else {
                            Icon(
                                imageVector = if (state.isRecording) Icons.Filled.GraphicEq else Icons.Filled.Mic,
                                contentDescription = null,
                                tint = glass.listening,
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "${state.elapsedSec}s / ${state.targetSec}s",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                LiveWaveformVisualizer(
                    amplitudes = state.amplitudes,
                    color = if (state.isRecording) glass.listening else glass.subtleText.copy(alpha = 0.4f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                )

                Spacer(Modifier.height(14.dp))

                val statusTitle = when {
                    state.savedSuccess -> tr(lang, "تم حفظ البصمة الصوتية محلياً بنجاح", "Local Voiceprint Saved")
                    state.isProcessing -> tr(lang, "جاري استخراج الخصائص الصوتية (MFCC و F0)...", "Extracting MFCC, F0 & Prosody...")
                    state.isRecording -> tr(lang, "اطلب من ${state.contact?.displayName} قراءة الجمل بصوت طبيعي", "Have ${state.contact?.displayName} read naturally")
                    else -> tr(lang, "سجّل ~60 ثانية من الصوت الحقيقي للشخص", "Record ~60 seconds of their real voice")
                }
                Text(
                    text = statusTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Error banner if any
        val err = if (lang == AppLanguage.AR) state.errorAr else state.errorEn
        if (!err.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            LiquidGlassCard(cornerRadius = 18.dp, accentTint = glass.danger, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.danger,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        // Extracted voiceprint profile summary after save
        if (state.savedSuccess && state.extractedProfile != null) {
            val vp = state.extractedProfile
            LiquidGlassCard(cornerRadius = 24.dp, accentTint = glass.safe, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = tr(lang, "ملخص البصمة الصوتية المحلية", "Local Acoustic Voiceprint"),
                        style = MaterialTheme.typography.titleMedium,
                        color = glass.safe
                    )
                    MetricRow(
                        label = tr(lang, "نطاق طبقة الصوت (F0)", "Pitch Range (F0)"),
                        value = "${vp.f0MinHz.toInt()} – ${vp.f0MaxHz.toInt()} Hz (μ=${vp.f0MeanHz.toInt()})"
                    )
                    MetricRow(
                        label = tr(lang, "مركز الطيف الصوتي", "Spectral Centroid"),
                        value = "${vp.spectralCentroidHz.toInt()} Hz"
                    )
                    MetricRow(
                        label = tr(lang, "سرعة الكلام ونمط الوقفات", "Speaking Rate & Pauses"),
                        value = "${"%.1f".format(vp.speakingRateSyllablesPerSec)} syl/s • ${(vp.pauseRatio * 100).toInt()}%"
                    )
                    MetricRow(
                        label = tr(lang, "معاملات MFCC", "MFCC Descriptors"),
                        value = tr(lang, "13 متوسط + 13 تباين (محفوظة محلياً فقط)", "13 Mean + 13 Var (On-device only)")
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = onBack,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("enrollment_done_button")
            ) {
                Text(tr(lang, "تم — العودة لجهات الاتصال", "Done — Back to Contacts"))
            }
        } else {
            // Reading Sentences Card
            LiquidGlassCard(cornerRadius = 24.dp, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr(lang, "جمل مقترحة للقراءة", "Sentences to Read Aloud"),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        LiquidGlassPill(accentTint = glass.listening) {
                            Text(
                                text = "${currentSentenceIdx + 1} / ${sentences.size}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    sentences.forEachIndexed { idx, sentence ->
                        val active = state.isRecording && idx == currentSentenceIdx
                        LiquidGlassCard(
                            cornerRadius = 16.dp,
                            accentTint = if (active) glass.listening else null,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = sentence,
                                style = if (active) MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
                                else MaterialTheme.typography.bodyMedium,
                                color = if (active) MaterialTheme.colorScheme.onSurface else glass.subtleText,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            if (!state.isRecording && !state.isProcessing) {
                Button(
                    onClick = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("start_enrollment_record_button")
                ) {
                    Icon(Icons.Filled.Mic, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(tr(lang, "بدء تسجيل البصمة (60 ثانية)", "Start Voice Recording (60s)"))
                }
            } else if (state.isRecording) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onBack,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                    ) {
                        Text(tr(lang, "إلغاء", "Cancel"))
                    }
                    Button(
                        enabled = state.elapsedSec >= 15,
                        onClick = onFinishEarly,
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = glass.safe),
                        modifier = Modifier
                            .weight(1.4f)
                            .height(52.dp)
                            .testTag("finish_enrollment_early_button")
                    ) {
                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (state.elapsedSec >= 15) {
                                tr(lang, "إنهاء وحفظ الآن", "Finish & Save")
                            } else {
                                tr(lang, "أكمل ${15 - state.elapsedSec}ث+", "Keep reading (${15 - state.elapsedSec}s+)")
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    val glass = LocalLiquidGlass.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = glass.subtleText
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
