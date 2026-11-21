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
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.model.MicTestStatus
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiveWaveformVisualizer
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.tr
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import com.example.viewmodel.MicTestUiState

@Composable
fun MicTestScreen(
    state: MicTestUiState,
    savedStatus: MicTestStatus,
    onRunTest: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current

    BackHandler(onBack = onBack)

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onRunTest()
    }

    val effectiveStatus = if (state.resultStatus != MicTestStatus.UNKNOWN) state.resultStatus else savedStatus

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 12.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("mic_test_back_button")) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = tr(lang, "رجوع", "Back"),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = tr(lang, "اختبار الميكروفون أثناء المكالمة", "Mic Test During Call"),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        LiquidGlassCard(
            cornerRadius = 26.dp,
            accentTint = when (effectiveStatus) {
                MicTestStatus.SUPPORTED -> glass.safe
                MicTestStatus.SILENCED -> glass.danger
                MicTestStatus.UNKNOWN -> glass.listening
            },
            strong = true,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when {
                    state.isRunning -> {
                        CircularProgressIndicator(color = glass.listening)
                        Text(
                            text = tr(lang, "جاري اختبار التقاط الصوت (تحدث الآن)...", "Testing mic capture (speak now)..."),
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                    }
                    effectiveStatus == MicTestStatus.SUPPORTED -> {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = glass.safe, modifier = Modifier.size(48.dp))
                        Text(
                            text = tr(lang, "الميكروفون يعمل بشكل ممتاز!", "Microphone Capture Supported!"),
                            style = MaterialTheme.typography.titleLarge,
                            color = glass.safe
                        )
                        Text(
                            text = tr(
                                lang,
                                "هاتفك يلتقط الصوت بوضوح. تذكّر فقط تشغيل مكبر الصوت أثناء المكالمات حتى يسمع أمان الطرف الآخر بوضوح.",
                                "Your device captures voice clearly. Remember to turn on speakerphone during calls so Aman hears the caller."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.subtleText,
                            textAlign = TextAlign.Center
                        )
                    }
                    effectiveStatus == MicTestStatus.SILENCED -> {
                        Icon(Icons.Filled.Error, contentDescription = null, tint = glass.danger, modifier = Modifier.size(48.dp))
                        Text(
                            text = tr(lang, "الميكروفون صامت أو محجوب أثناء المكالمة", "Microphone Silenced / Blocked"),
                            style = MaterialTheme.typography.titleLarge,
                            color = glass.danger,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = tr(
                                lang,
                                "لم يلتقط أمان أي إشارة صوتية. بعض هواتف أندرويد تمنع التطبيقات الأخرى من استخدام الميكروفون أثناء المكالمات الهاتفية. جرّب إعادة الاختبار أثناء التحدث، أو استخدم الوضع التجريبي إذا كان جهازك يحجب الميكروفون أثناء المكالمة.",
                                "No audio signal was detected. Some Android devices silence third-party mic capture during active cellular calls. Retry while speaking, or use Demo Mode if your device restricts in-call mic access."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.subtleText,
                            textAlign = TextAlign.Center
                        )
                    }
                    else -> {
                        Icon(Icons.Filled.Mic, contentDescription = null, tint = glass.listening, modifier = Modifier.size(48.dp))
                        Text(
                            text = tr(lang, "فحص التوافق قبل أول مكالمة", "First-Run Compatibility Check"),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = tr(
                                lang,
                                "اضغط «بدء الاختبار» وتحدث لمدة 4 ثوانٍ (ولأدق نتيجة، شغّل الاختبار أثناء مكالمة تجريبية على مكبر الصوت) ليتأكد أمان أن النظام لا يكتم الميكروفون.",
                                "Tap Run Test and speak for 4 seconds (for best accuracy, run during a test call on speakerphone) to confirm your phone does not silence the mic."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.subtleText,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                LiveWaveformVisualizer(
                    amplitudes = state.amplitudes,
                    color = glass.listening,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                )

                state.peakDb?.let { db ->
                    Text(
                        text = "Peak RMS: ${"%.1f".format(db)} dBFS",
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                        color = glass.subtleText
                    )
                }
            }
        }

        Button(
            enabled = !state.isRunning,
            onClick = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .testTag("run_mic_test_button")
        ) {
            Icon(Icons.Filled.Mic, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(
                text = tr(lang, "بدء اختبار الميكروفون (4 ثوانٍ)", "Run 4-Second Mic Test"),
                fontWeight = FontWeight.Bold
            )
        }
    }
}
