package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.ml.AntiSpoofConfig
import com.example.model.AppLanguage
import com.example.model.TestLabClip
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassPill
import com.example.ui.components.LiveWaveformVisualizer
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.tr
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import com.example.viewmodel.TestLabUiState
import java.util.Locale
import kotlin.math.roundToInt

private enum class TestLabTab { RECORD_CLIPS, CALIBRATE_THRESHOLD }

/**
 * Test Lab & Threshold Calibration screen (مختبر الاختبار والمعايرة):
 * - Replicates the exact raw speakerphone/mic capture path used during live calls (16 kHz mono,
 *   no NoiseSuppressor, no AEC, no AGC).
 * - Shows a live level meter (dBFS + waveform) and clipping warning while recording 10–20s clips.
 * - Immediately computes and displays the AASIST-L ONNX detector score right after recording.
 * - Lets the user label each clip ("Real human" or "AI voice") + optional tool/phone used,
 *   stores clips locally (WAV + Room DB), and exports `real/` & `fake/` folders + CSV for `eval_detector.py`.
 * - Provides an interactive threshold calibration tab showing false flags on real clips vs AI clips caught,
 *   a clear warning when < 30 clips per class, and a "Use this threshold" button.
 */
@Composable
fun TestLabScreen(
    state: TestLabUiState,
    clips: List<TestLabClip>,
    calibratedThreshold: Float?,
    onSetDurationSec: (Int) -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onSelectPendingClass: (isRealHuman: Boolean) -> Unit,
    onUpdateToolOrPhoneNote: (String) -> Unit,
    onSaveRecordedClip: () -> Unit,
    onDiscardPendingClip: () -> Unit,
    onDeleteClip: (TestLabClip) -> Unit,
    onExportDataset: () -> Unit,
    onImportOnnxModel: (Uri) -> Unit,
    onRescoreAllClips: () -> Unit,
    onApplyThreshold: (Float) -> Unit,
    onClearThreshold: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current
    val context = LocalContext.current

    BackHandler(onBack = onBack)

    var selectedTab by rememberSaveable { mutableStateOf(TestLabTab.RECORD_CLIPS) }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartRecording()
    }

    val modelFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onImportOnnxModel(uri)
        }
    }

    val realClips = remember(clips) { clips.filter { it.isRealHuman } }
    val fakeClips = remember(clips) { clips.filter { !it.isRealHuman } }
    val scoredRealClips = remember(realClips) { realClips.filter { it.detectorScore != null } }
    val scoredFakeClips = remember(fakeClips) { fakeClips.filter { it.detectorScore != null } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(top = 12.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("test_lab_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = tr(lang, "رجوع", "Back"),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Column {
                    Text(
                        text = tr(lang, "مختبر الاختبار والمعايرة", "Test Lab & Calibration"),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = tr(
                            lang,
                            "تسجيل مقاطع خام (مكبر الصوت ← الميكروفون) ومعايرة مؤشر AASIST-L",
                            "Raw speakerphone-to-mic capture & AASIST-L indicator calibration"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = glass.subtleText
                    )
                }
            }
        }

        // Calibration Status Banner (Rule: show "detector indicator: not calibrated" until calibrated)
        val isCalibrated = calibratedThreshold != null
        LiquidGlassCard(
            cornerRadius = 20.dp,
            accentTint = if (isCalibrated) glass.safe else glass.suspicious,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("test_lab_calibration_banner")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isCalibrated) {
                            tr(
                                lang,
                                "مؤشر الكاشف: مُعاير (الحد الفاصل = ${String.format(Locale.US, "%.2f", calibratedThreshold)})",
                                "Detector indicator: calibrated (threshold = ${String.format(Locale.US, "%.2f", calibratedThreshold)})"
                            )
                        } else {
                            tr(
                                lang,
                                "مؤشر الكاشف: غير مُعاير",
                                "Detector indicator: not calibrated"
                            )
                        },
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (isCalibrated) glass.safe else glass.suspicious
                    )
                    if (isCalibrated) {
                        TextButton(
                            onClick = onClearThreshold,
                            modifier = Modifier.testTag("test_lab_reset_threshold_button")
                        ) {
                            Text(
                                text = tr(lang, "إلغاء المعايرة", "Reset"),
                                style = MaterialTheme.typography.labelSmall,
                                color = glass.subtleText
                            )
                        }
                    }
                }
                Text(
                    text = if (isCalibrated) {
                        tr(
                            lang,
                            "يُستخدم مؤشر الكاشف كإشارة إضافية واحدة ضمن المؤشر الاصطناعي؛ قد يرفع المستوى إلى «مشبوه» لكن لا يرفعه إلى «خطر» بمفرده أبداً.",
                            "Detector score feeds into the synthetic indicator as one signal among others; it may raise risk to Suspicious, never Danger by itself."
                        )
                    } else {
                        tr(
                            lang,
                            "حتى تضبط الحد الفاصل من مقاطعك المسجلة، لن يؤثر مؤشر الكاشف على نتيجة المكالمة وسيُعرض للملاحظة فقط.",
                            "Until you set a threshold from your own labeled clips, the detector score does not affect call verdicts."
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.subtleText
                )
            }
        }

        // ONNX Model Status & Import Card
        LiquidGlassCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = Icons.Filled.Memory,
                            contentDescription = null,
                            tint = if (state.isModelLoaded) glass.safe else glass.suspicious,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = state.engineName,
                                style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                                color = if (state.isModelLoaded) glass.safe else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = state.modelDiagnostic,
                                style = MaterialTheme.typography.labelSmall,
                                color = glass.subtleText
                            )
                        }
                    }
                    LiquidGlassPill(
                        accentTint = MaterialTheme.colorScheme.primary,
                        onClick = { modelFilePicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.testTag("test_lab_import_onnx_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.FileUpload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = tr(lang, "استيراد ONNX", "Load .onnx"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                if (state.isModelLoaded && clips.any { it.detectorScore == null }) {
                    LiquidGlassPill(
                        accentTint = glass.safe,
                        onClick = onRescoreAllClips,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("test_lab_rescore_clips_button")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, tint = glass.safe, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = tr(lang, "إعادة حساب المؤشر للمقاطع المحفوظة", "Re-score saved clips with ONNX model"),
                                style = MaterialTheme.typography.labelMedium,
                                color = glass.safe
                            )
                        }
                    }
                }
            }
        }

        // Mode Switcher Tabs: Record Clips vs Threshold Calibration
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LiquidGlassPill(
                onClick = { selectedTab = TestLabTab.RECORD_CLIPS },
                accentTint = if (selectedTab == TestLabTab.RECORD_CLIPS) MaterialTheme.colorScheme.primary else null,
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_test_lab_record")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp, horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = null,
                        tint = if (selectedTab == TestLabTab.RECORD_CLIPS) MaterialTheme.colorScheme.primary else glass.subtleText,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tr(lang, "تسجيل المقاطع (${clips.size})", "Record Clips (${clips.size})"),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selectedTab == TestLabTab.RECORD_CLIPS) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            LiquidGlassPill(
                onClick = { selectedTab = TestLabTab.CALIBRATE_THRESHOLD },
                accentTint = if (selectedTab == TestLabTab.CALIBRATE_THRESHOLD) MaterialTheme.colorScheme.primary else null,
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_test_lab_calibrate")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp, horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        tint = if (selectedTab == TestLabTab.CALIBRATE_THRESHOLD) MaterialTheme.colorScheme.primary else glass.subtleText,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tr(lang, "معايرة الحد الفاصل", "Threshold Calibration"),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selectedTab == TestLabTab.CALIBRATE_THRESHOLD) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        if (selectedTab == TestLabTab.RECORD_CLIPS) {
            RecordAndLabelClipsSection(
                lang = lang,
                state = state,
                clips = clips,
                realCount = realClips.size,
                fakeCount = fakeClips.size,
                onSetDurationSec = onSetDurationSec,
                onRequestStartRecording = {
                    val hasPerm = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasPerm) {
                        onStartRecording()
                    } else {
                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onStopRecording = onStopRecording,
                onSelectPendingClass = onSelectPendingClass,
                onUpdateToolOrPhoneNote = onUpdateToolOrPhoneNote,
                onSaveRecordedClip = onSaveRecordedClip,
                onDiscardPendingClip = onDiscardPendingClip,
                onDeleteClip = onDeleteClip,
                onExportDataset = onExportDataset
            )
        } else {
            ThresholdCalibrationSection(
                lang = lang,
                realClips = realClips,
                fakeClips = fakeClips,
                scoredRealClips = scoredRealClips,
                scoredFakeClips = scoredFakeClips,
                savedThreshold = calibratedThreshold,
                onApplyThreshold = onApplyThreshold,
                onClearThreshold = onClearThreshold
            )
        }
    }
}

@Composable
private fun RecordAndLabelClipsSection(
    lang: AppLanguage,
    state: TestLabUiState,
    clips: List<TestLabClip>,
    realCount: Int,
    fakeCount: Int,
    onSetDurationSec: (Int) -> Unit,
    onRequestStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onSelectPendingClass: (Boolean) -> Unit,
    onUpdateToolOrPhoneNote: (String) -> Unit,
    onSaveRecordedClip: () -> Unit,
    onDiscardPendingClip: () -> Unit,
    onDeleteClip: (TestLabClip) -> Unit,
    onExportDataset: () -> Unit
) {
    val glass = LocalLiquidGlass.current

    // 1. Raw Recorder Card with Live Level Meter & Clipping Warning
    LiquidGlassCard(cornerRadius = 24.dp, modifier = Modifier.fillMaxWidth()) {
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
                Column {
                    Text(
                        text = tr(lang, "تسجيل مقطع صوتي خام (10–20 ثانية)", "Record Raw Clip (10–20s)"),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = tr(
                            lang,
                            "بدون حذف ضوضاء أو AEC أو AGC — نفس مسار المكالمة المباشرة",
                            "16 kHz mono raw path — no NoiseSuppressor, no AEC, no AGC"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = glass.subtleText
                    )
                }
            }

            // Duration selector: 10s, 15s, 20s
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(10, 15, 20).forEach { sec ->
                    val selected = state.targetDurationSec == sec
                    LiquidGlassPill(
                        onClick = { if (!state.isRecording) onSetDurationSec(sec) },
                        accentTint = if (selected) MaterialTheme.colorScheme.primary else null,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("test_lab_duration_${sec}s")
                    ) {
                        Text(
                            text = tr(lang, "$sec ثانية", "${sec}s"),
                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(vertical = 8.dp)
                        )
                    }
                }
            }

            // Live Level Meter & Waveform
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr(lang, "مستوى الإشارة المباشر:", "Live Input Level:"),
                        style = MaterialTheme.typography.labelSmall,
                        color = glass.subtleText
                    )
                    Text(
                        text = "${String.format(Locale.US, "%.1f", state.liveRmsDb)} dBFS",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = when {
                            state.clippingDetected -> glass.danger
                            state.liveRmsDb > -48f -> glass.safe
                            else -> glass.subtleText
                        }
                    )
                }

                // Normalized dBFS bar (-65 dBFS .. 0 dBFS)
                val meterFraction = ((state.liveRmsDb + 65f) / 65f).coerceIn(0.02f, 1f)
                LinearProgressIndicator(
                    progress = { meterFraction },
                    color = when {
                        state.clippingDetected || state.liveRmsDb > -1.5f -> glass.danger
                        state.liveRmsDb > -12f -> glass.suspicious
                        else -> glass.safe
                    },
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .testTag("test_lab_level_meter_bar")
                )

                LiveWaveformVisualizer(
                    amplitudes = state.amplitudes,
                    color = if (state.clippingDetected) glass.danger else MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                )
            }

            // Clipping Warning Banner
            AnimatedVisibility(visible = state.clippingDetected) {
                LiquidGlassCard(
                    cornerRadius = 14.dp,
                    accentTint = glass.danger,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("test_lab_clipping_warning")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = glass.danger,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = tr(
                                lang,
                                "تحذير تشبّع (Clipping): الصوت مرتفع جداً وقد يشوّه مؤشر الكاشف — اخفض صوت المكبر قليلاً",
                                "Clipping detected: input signal is saturating — lower speakerphone volume slightly"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.danger
                        )
                    }
                }
            }

            // Record / Stop Button
            if (!state.isRecording) {
                Button(
                    onClick = onRequestStartRecording,
                    enabled = !state.isScoringClip,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("test_lab_start_record_button")
                ) {
                    Icon(Icons.Filled.Mic, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(
                            lang,
                            "بدء تسجيل مقطع (${state.targetDurationSec} ثانية)",
                            "Record Clip (${state.targetDurationSec}s)"
                        ),
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                Button(
                    onClick = onStopRecording,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = glass.danger,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("test_lab_stop_record_button")
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(
                            lang,
                            "إيقاف التسجيل (${state.recordingElapsedSec} / ${state.targetDurationSec} ثانية)",
                            "Stop Recording (${state.recordingElapsedSec}s / ${state.targetDurationSec}s)"
                        ),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    // 2. Immediate Post-Recording Detector Score & Labeling Card
    AnimatedVisibility(visible = state.hasPendingClip || state.isScoringClip) {
        LiquidGlassCard(
            cornerRadius = 24.dp,
            accentTint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("test_lab_pending_clip_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = tr(lang, "نتيجة المقطع المسجّل وتصنيفه", "Recorded Clip Score & Label"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )

                // Immediate detector score box
                LiquidGlassCard(cornerRadius = 16.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr(lang, "مؤشر الكاشف (logits[1] - logits[0]):", "Detector indicator (logits[1] - logits[0]):"),
                                style = MaterialTheme.typography.labelMedium,
                                color = glass.subtleText
                            )
                            Text(
                                text = tr(
                                    lang,
                                    "القيمة الأعلى = أقرب للصوت البشري • المدة ${String.format(Locale.US, "%.1f", state.pendingDurationSec)}s",
                                    "Higher = more human • Duration ${String.format(Locale.US, "%.1f", state.pendingDurationSec)}s"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = glass.subtleText
                            )
                        }
                        Text(
                            text = when {
                                state.isScoringClip -> "..."
                                state.pendingDetectorScore != null ->
                                    String.format(Locale.US, "%.3f", state.pendingDetectorScore)
                                else -> tr(lang, "غير متاح (بدون نموذج)", "N/A (no model)")
                            },
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("test_lab_pending_score_value")
                        )
                    }
                }

                // Class Label Selector: "Real human" vs "AI voice"
                Text(
                    text = tr(lang, "تصنيف المقطع:", "Label this clip:"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LiquidGlassPill(
                        onClick = { onSelectPendingClass(true) },
                        accentTint = if (state.pendingIsRealHuman) glass.safe else null,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("label_real_human_button")
                    ) {
                        Text(
                            text = tr(lang, "صوت بشري حقيقي (Real human)", "Real human"),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (state.pendingIsRealHuman) FontWeight.Bold else FontWeight.Normal
                            ),
                            color = if (state.pendingIsRealHuman) glass.safe else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(vertical = 10.dp, horizontal = 8.dp)
                        )
                    }

                    LiquidGlassPill(
                        onClick = { onSelectPendingClass(false) },
                        accentTint = if (!state.pendingIsRealHuman) glass.danger else null,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("label_ai_voice_button")
                    ) {
                        Text(
                            text = tr(lang, "صوت ذكاء اصطناعي (AI voice)", "AI voice"),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (!state.pendingIsRealHuman) FontWeight.Bold else FontWeight.Normal
                            ),
                            color = if (!state.pendingIsRealHuman) glass.danger else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(vertical = 10.dp, horizontal = 8.dp)
                        )
                    }
                }

                // Optional tool / phone used
                OutlinedTextField(
                    value = state.pendingToolOrPhoneNote,
                    onValueChange = onUpdateToolOrPhoneNote,
                    singleLine = true,
                    label = {
                        Text(
                            tr(
                                lang,
                                "الأداة أو الهاتف المستخدم (اختياري)",
                                "Tool or phone used (optional)"
                            )
                        )
                    },
                    placeholder = {
                        Text(
                            tr(
                                lang,
                                "مثال: ElevenLabs / مكبر Galaxy S24 / WhatsApp",
                                "e.g. ElevenLabs / Galaxy S24 speaker / WhatsApp"
                            )
                        )
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("test_lab_tool_note_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onSaveRecordedClip,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("test_lab_save_clip_button")
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(lang, "حفظ المقطع (WAV)", "Save Clip (WAV)"))
                    }
                    TextButton(
                        onClick = onDiscardPendingClip,
                        modifier = Modifier.testTag("test_lab_discard_clip_button")
                    ) {
                        Text(tr(lang, "تجاهل", "Discard"), color = glass.subtleText)
                    }
                }
            }
        }
    }

    // 3. Stored Clips Summary & Export (`real/` & `fake/` folders + CSV)
    LiquidGlassCard(cornerRadius = 24.dp, modifier = Modifier.fillMaxWidth()) {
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
                Column {
                    Text(
                        text = tr(lang, "المقاطع المحفوظة محلياً والتصدير", "Saved Local Clips & Export"),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = tr(
                            lang,
                            "بشري حقيقي (real): $realCount • ذكاء اصطناعي (fake): $fakeCount",
                            "Real human (real/): $realCount • AI voice (fake/): $fakeCount"
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = glass.subtleText
                    )
                }

                Button(
                    onClick = onExportDataset,
                    enabled = clips.isNotEmpty() && !state.isExporting,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.testTag("test_lab_export_button")
                ) {
                    Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(lang, "تصدير WAV + CSV", "Export WAV + CSV"))
                }
            }

            if (!state.lastExportPath.isNullOrBlank()) {
                LiquidGlassCard(
                    cornerRadius = 14.dp,
                    accentTint = glass.safe,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("test_lab_export_result_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = tr(
                                lang,
                                "تم تصدير مجلدي real/ و fake/ وملف scores_labels.csv بنجاح:",
                                "Exported real/ and fake/ WAV folders + scores_labels.csv:"
                            ),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = glass.safe
                        )
                        Text(
                            text = state.lastExportPath,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            if (clips.isEmpty()) {
                Text(
                    text = tr(
                        lang,
                        "لا توجد مقاطع محفوظة بعد. سجّل مقاطع لصوت بشري حقيقي وأخرى لصوت ذكاء اصطناعي عبر مكبر الصوت لمعايرة الحد الفاصل.",
                        "No clips recorded yet. Record real human and AI voice clips over speakerphone to calibrate your threshold."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.subtleText
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    clips.forEach { clip ->
                        SavedClipRow(
                            lang = lang,
                            clip = clip,
                            onDelete = { onDeleteClip(clip) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedClipRow(
    lang: AppLanguage,
    clip: TestLabClip,
    onDelete: () -> Unit
) {
    val glass = LocalLiquidGlass.current
    val badgeColor = if (clip.isRealHuman) glass.safe else glass.danger

    LiquidGlassCard(cornerRadius = 16.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(badgeColor)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (clip.isRealHuman) {
                                tr(lang, "صوت بشري حقيقي", "Real human")
                            } else {
                                tr(lang, "صوت ذكاء اصطناعي", "AI voice")
                            },
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = badgeColor
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${clip.durationSec}s",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = glass.subtleText
                        )
                        if (clip.clipped) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "CLIP",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = glass.danger
                            )
                        }
                    }
                    if (clip.toolOrPhoneNote.isNotBlank()) {
                        Text(
                            text = clip.toolOrPhoneNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = clip.fileName,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = glass.subtleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = clip.detectorScore?.let { String.format(Locale.US, "%.2f", it) }
                        ?: tr(lang, "بدون نموذج", "No score"),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = tr(lang, "مؤشر الكاشف", "Indicator"),
                    style = MaterialTheme.typography.labelSmall,
                    color = glass.subtleText
                )
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = tr(lang, "حذف المقطع", "Delete clip"),
                    tint = glass.subtleText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun ThresholdCalibrationSection(
    lang: AppLanguage,
    realClips: List<TestLabClip>,
    fakeClips: List<TestLabClip>,
    scoredRealClips: List<TestLabClip>,
    scoredFakeClips: List<TestLabClip>,
    savedThreshold: Float?,
    onApplyThreshold: (Float) -> Unit,
    onClearThreshold: () -> Unit
) {
    val glass = LocalLiquidGlass.current

    val allScores = remember(scoredRealClips, scoredFakeClips) {
        (scoredRealClips.mapNotNull { it.detectorScore } + scoredFakeClips.mapNotNull { it.detectorScore })
    }
    val minSlider = remember(allScores) {
        val minVal = allScores.minOrNull() ?: -6.0f
        minOf(-6.0f, minVal - 1.0f)
    }
    val maxSlider = remember(allScores) {
        val maxVal = allScores.maxOrNull() ?: 6.0f
        maxOf(6.0f, maxVal + 1.0f)
    }

    var candidateThreshold by rememberSaveable(savedThreshold) {
        mutableFloatStateOf(savedThreshold ?: 0.0f)
    }

    val realCount = realClips.size
    val fakeCount = fakeClips.size
    val tooFewClips = realCount < AntiSpoofConfig.MIN_CLIPS_PER_CLASS_TO_TRUST ||
        fakeCount < AntiSpoofConfig.MIN_CLIPS_PER_CLASS_TO_TRUST

    // Per eval_detector.py: score = logits[1] - logits[0] (higher = more human).
    // Score < threshold => flagged as possibly AI.
    val realFalselyFlagged = scoredRealClips.count { (it.detectorScore ?: Float.MAX_VALUE) < candidateThreshold }
    val aiClipsCaught = scoredFakeClips.count { (it.detectorScore ?: Float.MAX_VALUE) < candidateThreshold }

    // 1. Mandatory < 30 clips per class warning
    if (tooFewClips) {
        LiquidGlassCard(
            cornerRadius = 20.dp,
            accentTint = glass.suspicious,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("too_few_clips_warning_card")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = glass.suspicious,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = tr(
                            lang,
                            "عدد المقاطع قليل ولا يكفي للوثوق بالمعايرة",
                            "Too few clips to trust"
                        ),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = glass.suspicious
                    )
                    Text(
                        text = tr(
                            lang,
                            "لديك حالياً $realCount مقطع بشري و $fakeCount مقطع ذكاء اصطناعي. يُنصح بتسجيل 30 مقطعاً على الأقل لكل فئة للحصول على حد فاصل موثوق.",
                            "You currently have $realCount real human clips and $fakeCount AI voice clips. Record at least 30 clips per class before trusting the threshold."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }

    // 2. Interactive Threshold Slider & Confusion Counts
    LiquidGlassCard(cornerRadius = 24.dp, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = tr(lang, "ضبط الحد الفاصل (Threshold)", "Adjust Threshold"),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = tr(
                    lang,
                    "النتيجة الأقل من الحد الفاصل تُصنّف كمؤشر على صوت ذكاء اصطناعي محتمل (Score < Threshold).",
                    "Scores below the threshold are flagged as a synthetic voice indicator (Score < Threshold)."
                ),
                style = MaterialTheme.typography.bodySmall,
                color = glass.subtleText
            )

            // Fine adjustment row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = {
                        candidateThreshold = ((candidateThreshold - 0.05f) * 100f).roundToInt() / 100f
                    },
                    modifier = Modifier.testTag("threshold_decrease_button")
                ) {
                    Icon(Icons.Filled.Remove, contentDescription = tr(lang, "تقليل", "Decrease"))
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = String.format(Locale.US, "%.2f", candidateThreshold),
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("candidate_threshold_text")
                    )
                    Text(
                        text = tr(lang, "الحد الفاصل المختار", "Candidate threshold"),
                        style = MaterialTheme.typography.labelSmall,
                        color = glass.subtleText
                    )
                }

                IconButton(
                    onClick = {
                        candidateThreshold = ((candidateThreshold + 0.05f) * 100f).roundToInt() / 100f
                    },
                    modifier = Modifier.testTag("threshold_increase_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = tr(lang, "زيادة", "Increase"))
                }
            }

            Slider(
                value = candidateThreshold.coerceIn(minSlider, maxSlider),
                onValueChange = { raw ->
                    candidateThreshold = (raw * 100f).roundToInt() / 100f
                },
                valueRange = minSlider..maxSlider,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("threshold_calibration_slider")
            )

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
            )

            // Live evaluation metrics on labeled clips
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiquidGlassCard(
                    cornerRadius = 18.dp,
                    accentTint = if (realFalselyFlagged == 0) glass.safe else glass.suspicious,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("real_falsely_flagged_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "$realFalselyFlagged / ${scoredRealClips.size}",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = if (realFalselyFlagged == 0) glass.safe else glass.suspicious
                        )
                        Text(
                            text = tr(
                                lang,
                                "مقاطع بشرية صُنّفت خطأً",
                                "Real clips falsely flagged"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = glass.subtleText
                        )
                    }
                }

                LiquidGlassCard(
                    cornerRadius = 18.dp,
                    accentTint = glass.safe,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_clips_caught_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "$aiClipsCaught / ${scoredFakeClips.size}",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = glass.safe
                        )
                        Text(
                            text = tr(
                                lang,
                                "مقاطع ذكاء اصطناعي تم رصدها",
                                "AI clips caught"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = glass.subtleText
                        )
                    }
                }
            }

            if (scoredRealClips.isEmpty() && scoredFakeClips.isEmpty() && (realClips.isNotEmpty() || fakeClips.isNotEmpty())) {
                Text(
                    text = tr(
                        lang,
                        "ملاحظة: المقاطع المسجلة لا تحتوي على نتيجة كاشف بعد لأن ملف antispoof.onnx غير محمّل. يمكنك استيراد النموذج وإعادة حساب المؤشر، أو إدخال الحد الفاصل الناتج من سكربت eval_detector.py مباشرة.",
                        "Note: Saved clips have no ONNX score yet because antispoof.onnx is not loaded. You can import the model and re-score, or set the threshold printed by eval_detector.py directly."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.subtleText
                )
            }

            Button(
                onClick = { onApplyThreshold(candidateThreshold) },
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("use_this_threshold_button")
            ) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = tr(
                        lang,
                        "اعتماد هذا الحد الفاصل (${String.format(Locale.US, "%.2f", candidateThreshold)})",
                        "Use this threshold (${String.format(Locale.US, "%.2f", candidateThreshold)})"
                    ),
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
