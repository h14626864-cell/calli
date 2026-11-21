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
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.ui.components.LiquidGlassCard
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.tr
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import com.example.viewmodel.DemoModeUiState

@Composable
fun DemoModeScreen(
    state: DemoModeUiState,
    onPickRealAudio: (android.net.Uri) -> Unit,
    onPickSuspectAudio: (android.net.Uri) -> Unit,
    onRecordRealSample: () -> Unit,
    onRecordSuspectSample: () -> Unit,
    onStopRecording: () -> Unit,
    onSetFastReplay: (Boolean) -> Unit,
    onStartReplay: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current

    BackHandler(onBack = onBack)

    // Zero-permission Android Storage Access Framework document pickers (Play Policy compliant)
    val realPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onPickRealAudio) }

    val suspectPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onPickSuspectAudio) }

    val micForRealLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) onRecordRealSample() }

    val micForSuspectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) onRecordSuspectSample() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(top = 12.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("demo_back_button")) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = tr(lang, "رجوع", "Back"),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(Modifier.width(6.dp))
            Column {
                Text(
                    text = tr(lang, "الوضع التجريبي المباشر", "Live Pipeline Demo Mode"),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = tr(
                        lang,
                        "اختر ملفين صوتيين (حقيقي مقابل مشتبه به) ومرّرهما عبر نفس محرك التحليل المباشر",
                        "Pick two audio files (real vs suspect) and replay them through the real live pipeline"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.subtleText
                )
            }
        }

        // Slot 1: Real Voice Reference
        LiquidGlassCard(
            cornerRadius = 24.dp,
            accentTint = if (state.realVoiceprint != null) glass.safe else glass.listening,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (state.realVoiceprint != null) Icons.Filled.CheckCircle else Icons.Filled.AudioFile,
                        contentDescription = null,
                        tint = if (state.realVoiceprint != null) glass.safe else glass.listening
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(lang, "1. الصوت الحقيقي (البصمة المرجعية)", "1. Real Voice (Reference Voiceprint)"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (state.isLoadingReal) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(tr(lang, "جاري استخراج البصمة الصوتية...", "Extracting local voiceprint..."), style = MaterialTheme.typography.bodySmall)
                    }
                } else if (state.realVoiceprint != null) {
                    val vp = state.realVoiceprint
                    Text(
                        text = "${state.realFileName} (${state.realDurationSec}s • F0 ${vp.f0MeanHz.toInt()} Hz)",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = glass.safe
                    )
                } else {
                    Text(
                        text = tr(
                            lang,
                            "اختر ملف صوتي للشخص الحقيقي (WAV / MP3 / M4A) أو سجّل عينة سريعة",
                            "Pick a real voice audio file (WAV / MP3 / M4A) or record a quick sample"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.subtleText
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { realPicker.launch(arrayOf("audio/*")) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("demo_pick_real_button")
                    ) {
                        Icon(Icons.Filled.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(lang, "اختيار ملف", "Pick File"))
                    }
                    OutlinedButton(
                        onClick = {
                            if (state.isRecordingReal) onStopRecording()
                            else micForRealLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("demo_record_real_button")
                    ) {
                        Icon(
                            imageVector = if (state.isRecordingReal) Icons.Filled.Stop else Icons.Filled.Mic,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (state.isRecordingReal) "${tr(lang, "إيقاف", "Stop")} (${state.recordingSec}s)"
                            else tr(lang, "تسجيل عينة", "Record")
                        )
                    }
                }
            }
        }

        // Slot 2: Suspect Voice Audio
        LiquidGlassCard(
            cornerRadius = 24.dp,
            accentTint = if (state.suspectPcm != null) glass.suspicious else null,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (state.suspectPcm != null) Icons.Filled.CheckCircle else Icons.Filled.Science,
                        contentDescription = null,
                        tint = if (state.suspectPcm != null) glass.suspicious else MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(lang, "2. المكالمة المشتبه بها (للتحليل المباشر)", "2. Suspect Call Audio (To Replay Live)"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (state.isLoadingSuspect) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(tr(lang, "جاري فك ترميز الملف الصوتي...", "Decoding audio into 16kHz PCM..."), style = MaterialTheme.typography.bodySmall)
                    }
                } else if (state.suspectPcm != null) {
                    Text(
                        text = "${state.suspectFileName} (${state.suspectDurationSec}s • ${(state.suspectDurationSec + 4) / 5} × 5s chunks)",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = glass.suspicious
                    )
                } else {
                    Text(
                        text = tr(
                            lang,
                            "اختر ملف المكالمة المشتبه بها (يُفضل 25 ثانية فأكثر لرؤية التقييم عند 20ث والتحديثات بعدها)",
                            "Pick a suspect audio file (25s+ recommended to see the 20s verdict reveal & rolling updates)"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.subtleText
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { suspectPicker.launch(arrayOf("audio/*")) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("demo_pick_suspect_button")
                    ) {
                        Icon(Icons.Filled.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(lang, "اختيار ملف", "Pick File"))
                    }
                    OutlinedButton(
                        onClick = {
                            if (state.isRecordingSuspect) onStopRecording()
                            else micForSuspectLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("demo_record_suspect_button")
                    ) {
                        Icon(
                            imageVector = if (state.isRecordingSuspect) Icons.Filled.Stop else Icons.Filled.Mic,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (state.isRecordingSuspect) "${tr(lang, "إيقاف", "Stop")} (${state.recordingSec}s)"
                            else tr(lang, "تسجيل عينة", "Record")
                        )
                    }
                }
            }
        }

        // Fast Replay Option
        LiquidGlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr(lang, "تسريع التشغيل التجريبي (2x)", "Fast Demo Replay (2x)"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = tr(
                            lang,
                            "يرسل نفس مقاطع الـ 5 ثوانٍ الحقيقية بنصف وقت الانتظار",
                            "Streams the exact same 5s audio chunks in half the wait time"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.subtleText
                    )
                }
                Switch(
                    checked = state.fastReplay2x,
                    onCheckedChange = onSetFastReplay,
                    modifier = Modifier.testTag("demo_fast_replay_switch")
                )
            }
        }

        val err = if (lang == AppLanguage.AR) state.errorAr else state.errorEn
        if (!err.isNullOrBlank()) {
            LiquidGlassCard(cornerRadius = 16.dp, accentTint = glass.danger, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.danger,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        Button(
            enabled = state.suspectPcm != null && !state.isLoadingReal && !state.isLoadingSuspect &&
                !state.isRecordingReal && !state.isRecordingSuspect,
            onClick = onStartReplay,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("start_demo_replay_button")
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(
                text = tr(lang, "تشغيل التحليل المباشر الآن", "Start Live Pipeline Replay"),
                fontWeight = FontWeight.Bold
            )
        }
    }
}
