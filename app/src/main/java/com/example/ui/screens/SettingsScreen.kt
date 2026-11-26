package com.example.ui.screens

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.telecom.TelecomManager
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
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.AmanSettings
import com.example.model.AppLanguage
import com.example.model.MicTestStatus
import com.example.model.SensitivityLevel
import com.example.model.ThemeMode
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassPill
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.tr
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

import androidx.compose.material.icons.filled.Tune
import java.util.Locale

@Composable
fun SettingsScreen(
    settings: AmanSettings,
    isDefaultDialer: Boolean,
    onRefreshDefaultDialer: () -> Unit,
    denoiserEngine: Pair<String, Boolean>,
    verifierEngine: Pair<String, Boolean>,
    antiSpoofEngine: Pair<String, Boolean> = "ONNX AASIST-L" to false,
    onSetLanguage: (AppLanguage) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetFamilySafeWord: (String) -> Unit,
    onSetSensitivity: (SensitivityLevel) -> Unit,
    onSetLiveNotesEnabled: (Boolean) -> Unit,
    onSetAiConsentGranted: (Boolean) -> Unit,
    onOpenMicTest: () -> Unit,
    onOpenDemoMode: () -> Unit,
    onOpenTestLab: () -> Unit = {},
    onDeleteAllVoiceData: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current
    val context = LocalContext.current

    var safeWordInput by remember { mutableStateOf(settings.familySafeWord) }
    var showWipeConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(settings.familySafeWord) {
        if (safeWordInput != settings.familySafeWord) {
            safeWordInput = settings.familySafeWord
        }
    }

    val roleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshDefaultDialer()
    }

    fun launchDialerRoleRequest() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = context.getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER) &&
                    !rm.isRoleHeld(RoleManager.ROLE_DIALER)
                ) {
                    roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER))
                }
            } else {
                @Suppress("DEPRECATION")
                val intent = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).putExtra(
                    TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME,
                    context.packageName
                )
                roleLauncher.launch(intent)
            }
        } catch (_: Exception) {
            onRefreshDefaultDialer()
        }
    }

    val dialerPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // Android may reject ROLE_DIALER until the sensitive phone permissions
        // are granted, so always request the role only after this callback.
        launchDialerRoleRequest()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = tr(lang, "الإعدادات والخصوصية", "Settings & Privacy"),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )

        // Language & Theme Glass Card
        LiquidGlassCard(cornerRadius = 24.dp, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = tr(lang, "اللغة والمظهر", "Language & Appearance"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SegmentedGlassOption(
                        label = "العربية (RTL)",
                        selected = settings.language == AppLanguage.AR,
                        onClick = { onSetLanguage(AppLanguage.AR) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lang_arabic_button")
                    )
                    SegmentedGlassOption(
                        label = "English (LTR)",
                        selected = settings.language == AppLanguage.EN,
                        onClick = { onSetLanguage(AppLanguage.EN) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lang_english_button")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SegmentedGlassOption(
                        label = tr(lang, "داكن", "Dark"),
                        selected = settings.themeMode == ThemeMode.DARK,
                        onClick = { onSetThemeMode(ThemeMode.DARK) },
                        modifier = Modifier.weight(1f).testTag("theme_dark_button")
                    )
                    SegmentedGlassOption(
                        label = tr(lang, "فاتح", "Light"),
                        selected = settings.themeMode == ThemeMode.LIGHT,
                        onClick = { onSetThemeMode(ThemeMode.LIGHT) },
                        modifier = Modifier.weight(1f).testTag("theme_light_button")
                    )
                    SegmentedGlassOption(
                        label = tr(lang, "النظام", "System"),
                        selected = settings.themeMode == ThemeMode.SYSTEM,
                        onClick = { onSetThemeMode(ThemeMode.SYSTEM) },
                        modifier = Modifier.weight(1f).testTag("theme_system_button")
                    )
                }
            }
        }

        // Family Safe Word Card
        LiquidGlassCard(cornerRadius = 24.dp, accentTint = glass.listening, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = glass.listening, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(lang, "كلمة الأمان العائلية", "Family Safe Word"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = tr(
                        lang,
                        "كلمة سرية متفق عليها مع عائلتك؛ تظهر بزر سريع للتحقق أثناء المكالمات المشبوهة.",
                        "A secret word shared with family; shown as a quick verification action during suspicious calls."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.subtleText
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = safeWordInput,
                        onValueChange = { safeWordInput = it },
                        singleLine = true,
                        placeholder = { Text(tr(lang, "مثال: نخلة جدة", "e.g. Blue Cedar")) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("family_safe_word_input")
                    )
                    Button(
                        onClick = { onSetFamilySafeWord(safeWordInput) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.testTag("save_safe_word_button")
                    ) {
                        Text(tr(lang, "حفظ", "Save"))
                    }
                }
            }
        }

        // Detection Sensitivity & Live Notes
        LiquidGlassCard(cornerRadius = 24.dp, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = tr(lang, "حساسية الكشف", "Detection Sensitivity"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SegmentedGlassOption(
                        label = tr(lang, "منخفضة", "Low"),
                        selected = settings.sensitivity == SensitivityLevel.LOW,
                        onClick = { onSetSensitivity(SensitivityLevel.LOW) },
                        modifier = Modifier.weight(1f).testTag("sensitivity_low")
                    )
                    SegmentedGlassOption(
                        label = tr(lang, "متوازنة", "Balanced"),
                        selected = settings.sensitivity == SensitivityLevel.BALANCED,
                        onClick = { onSetSensitivity(SensitivityLevel.BALANCED) },
                        modifier = Modifier.weight(1f).testTag("sensitivity_balanced")
                    )
                    SegmentedGlassOption(
                        label = tr(lang, "عالية", "High"),
                        selected = settings.sensitivity == SensitivityLevel.HIGH,
                        onClick = { onSetSensitivity(SensitivityLevel.HIGH) },
                        modifier = Modifier.weight(1f).testTag("sensitivity_high")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tr(lang, "ملاحظات التحليل المباشر", "Live Call Notes Feed"),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = tr(
                                lang,
                                "عرض فقاعات زمنية قصيرة وهادئة أثناء المكالمة",
                                "Show short, calm timestamped bubbles during calls"
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.subtleText
                        )
                    }
                    Switch(
                        checked = settings.liveNotesEnabled,
                        onCheckedChange = onSetLiveNotesEnabled,
                        modifier = Modifier.testTag("toggle_live_notes_switch")
                    )
                }
            }
        }

        // Tools: Mic Test, Default Dialer, Demo Mode
        LiquidGlassCard(cornerRadius = 24.dp, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = tr(lang, "أدوات الاتصال والاختبار", "Dialer & Diagnostics"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                val micStatusText = when (settings.micTestStatus) {
                    MicTestStatus.SUPPORTED -> tr(lang, "مدعوم", "Supported")
                    MicTestStatus.SILENCED -> tr(lang, "مكتوم/غير مدعوم", "Silenced")
                    MicTestStatus.UNKNOWN -> tr(lang, "لم يُختبر", "Not tested")
                }

                ActionSettingsRow(
                    icon = Icons.Filled.Mic,
                    title = tr(lang, "اختبار الميكروفون أثناء المكالمة", "Mic Test During Call"),
                    subtitle = "${tr(lang, "الحالة:", "Status:")} $micStatusText",
                    actionLabel = tr(lang, "اختبار", "Test"),
                    onClick = onOpenMicTest,
                    testTag = "settings_mic_test_button"
                )

                ActionSettingsRow(
                    icon = Icons.Filled.PhoneInTalk,
                    title = tr(lang, "تطبيق الاتصال الأساسي", "Default Phone App"),
                    subtitle = if (isDefaultDialer) {
                        tr(
                            lang,
                            "مفعّل — أمان يعرض شاشة الاتصال الكاملة للمكالمات الواردة والصادرة",
                            "Active — Aman renders the full-screen native call UI"
                        )
                    } else {
                        tr(
                            lang,
                            "لتشغيل واجهة أمان الكاملة للرد والاتصال فوق شاشة القفل",
                            "Enable Aman's full-screen incoming & outgoing call UI"
                        )
                    },
                    actionLabel = if (isDefaultDialer) tr(lang, "مفعّل ✓", "Active ✓") else tr(lang, "تفعيل", "Set"),
                    onClick = {
                        if (!isDefaultDialer) {
                            dialerPermissionsLauncher.launch(
                                arrayOf(
                                    Manifest.permission.CALL_PHONE,
                                    Manifest.permission.READ_PHONE_STATE,
                                    Manifest.permission.READ_CALL_LOG,
                                    Manifest.permission.WRITE_CALL_LOG,
                                    Manifest.permission.ANSWER_PHONE_CALLS,
                                    Manifest.permission.READ_PHONE_NUMBERS
                                )
                            )
                        } else {
                            onRefreshDefaultDialer()
                        }
                    },
                    testTag = "settings_default_dialer_button"
                )

                ActionSettingsRow(
                    icon = Icons.Filled.Science,
                    title = tr(lang, "الوضع التجريبي (ملفان صوتيان)", "Demo Mode (Real vs Suspect Audio)"),
                    subtitle = tr(
                        lang,
                        "اختبر خط التحليل الكامل بدون مكالمة حقيقية",
                        "Replay real vs suspect audio through the live pipeline"
                    ),
                    actionLabel = tr(lang, "فتح", "Open"),
                    onClick = onOpenDemoMode,
                    testTag = "settings_demo_mode_button"
                )

                val calLabel = settings.antiSpoofThreshold?.let {
                    tr(
                        lang,
                        "مؤشر الكاشف: مُعاير (${String.format(Locale.US, "%.2f", it)})",
                        "Detector indicator: calibrated (${String.format(Locale.US, "%.2f", it)})"
                    )
                } ?: tr(
                    lang,
                    "مؤشر الكاشف: غير مُعاير",
                    "Detector indicator: not calibrated"
                )

                ActionSettingsRow(
                    icon = Icons.Filled.Tune,
                    title = tr(lang, "مختبر الاختبار والمعايرة (Test Lab)", "Test Lab & Threshold Calibration"),
                    subtitle = "$calLabel • ${tr(lang, "تسجيل مقاطع خام وتصدير WAV + CSV", "Record raw clips & export WAV + CSV")}",
                    actionLabel = tr(lang, "المختبر", "Test Lab"),
                    onClick = onOpenTestLab,
                    testTag = "settings_test_lab_button"
                )
            }
        }

        // On-Device ML Models Status
        LiquidGlassCard(cornerRadius = 24.dp, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(lang, "محركات الصوت على الجهاز (ONNX / DSP)", "On-Device Audio Engines (ONNX / DSP)"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = "• Anti-Spoof: ${antiSpoofEngine.first}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = if (antiSpoofEngine.second) glass.safe else glass.subtleText
                )
                Text(
                    text = "• Denoiser: ${denoiserEngine.first}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = if (denoiserEngine.second) glass.safe else glass.subtleText
                )
                Text(
                    text = "• Verifier: ${verifierEngine.first}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = if (verifierEngine.second) glass.safe else glass.subtleText
                )
                Text(
                    text = tr(
                        lang,
                        "لتفعيل نماذج ONNX العصبية ضع الملفات في: assets/models/antispoof.onnx أو استورد ملف antispoof.onnx من داخل «مختبر الاختبار والمعايرة»",
                        "Place ONNX models in assets/models/antispoof.onnx (or import antispoof.onnx directly inside Test Lab)"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = glass.subtleText
                )
            }
        }

        // Far-end call audio through Shizuku (clean caller audio, no speakerphone needed)
        run {
            val shizukuCtx = LocalContext.current
            val readiness by com.example.shizuku.ShizukuAudioBridge.readinessFlow.collectAsState()
            LaunchedEffect(Unit) {
                com.example.shizuku.ShizukuAudioBridge.init(shizukuCtx)
                com.example.shizuku.ShizukuAudioBridge.refresh()
            }
            val ready = readiness == com.example.shizuku.ShizukuAudioBridge.Readiness.READY
            LiquidGlassCard(
                cornerRadius = 24.dp,
                accentTint = if (ready) glass.safe else glass.danger,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PhoneInTalk, contentDescription = null, tint = if (ready) glass.safe else glass.danger, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = tr(lang, "سماع صوت الطرف الآخر (Shizuku)", "Hear the other caller (Shizuku)"),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = when (readiness) {
                            com.example.shizuku.ShizukuAudioBridge.Readiness.READY -> tr(lang, "جاهز: أمان سيسمع صوت الطرف الآخر مباشرة بدون مكبر الصوت.", "Ready: Aman will hear the caller directly, no speakerphone needed.")
                            com.example.shizuku.ShizukuAudioBridge.Readiness.NEEDS_PERMISSION -> tr(lang, "Shizuku شغّال. اضغط «منح الصلاحية» ووافق على الطلب.", "Shizuku is running. Tap Grant permission and approve.")
                            com.example.shizuku.ShizukuAudioBridge.Readiness.NOT_RUNNING -> tr(lang, "Shizuku مثبّت لكنه غير شغّال. افتحه واختر «بدء عبر التصحيح اللاسلكي» (Wireless debugging)، وكرّر ذلك بعد كل إعادة تشغيل للموبايل.", "Shizuku is installed but not running. Open it and start via Wireless debugging; repeat after every reboot.")
                            com.example.shizuku.ShizukuAudioBridge.Readiness.NOT_INSTALLED -> tr(lang, "أندرويد يمنع التطبيقات من سماع المكالمة. حمّل Shizuku (تطبيق مساعد مجاني) ليسمح لأمان بسماع صوت الطرف الآخر. بدونه سيعمل أمان بمكبر الصوت والمايك وقد لا يسمع شيئاً.", "Android blocks apps from hearing calls. Install Shizuku (a free helper app) so Aman can hear the caller. Without it Aman falls back to speakerphone + mic and may hear nothing.")
                            com.example.shizuku.ShizukuAudioBridge.Readiness.UNSUPPORTED -> tr(lang, "هذه الميزة تتطلب أندرويد 11 أو أحدث.", "This needs Android 11 or newer.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.subtleText
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (readiness) {
                            com.example.shizuku.ShizukuAudioBridge.Readiness.NOT_INSTALLED -> TextButton(onClick = {
                                shizukuCtx.startActivity(
                                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse(com.example.shizuku.ShizukuAudioBridge.DOWNLOAD_URL))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }) { Text(tr(lang, "تحميل Shizuku", "Download Shizuku")) }
                            com.example.shizuku.ShizukuAudioBridge.Readiness.NOT_RUNNING -> TextButton(onClick = {
                                shizukuCtx.packageManager
                                    .getLaunchIntentForPackage(com.example.shizuku.ShizukuAudioBridge.SHIZUKU_PACKAGE)
                                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    ?.let { shizukuCtx.startActivity(it) }
                            }) { Text(tr(lang, "فتح Shizuku", "Open Shizuku")) }
                            com.example.shizuku.ShizukuAudioBridge.Readiness.NEEDS_PERMISSION -> TextButton(onClick = {
                                com.example.shizuku.ShizukuAudioBridge.requestPermission()
                            }) { Text(tr(lang, "منح الصلاحية", "Grant permission")) }
                            else -> {}
                        }
                        TextButton(onClick = { com.example.shizuku.ShizukuAudioBridge.refresh() }) {
                            Text(tr(lang, "تحقق مرة أخرى", "Check again"))
                        }
                    }
                }
            }
        }

        // Privacy Note & Consent + Wipe All Data
        LiquidGlassCard(cornerRadius = 24.dp, accentTint = glass.safe, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PrivacyTip, contentDescription = null, tint = glass.safe, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(lang, "الخصوصية وموافقة التحليل", "Privacy & Analysis Consent"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = tr(
                        lang,
                        "تُعالَج البصمة الصوتية محلياً على جهازك. أثناء المكالمة، يُبث الصوت الحي إلى Modulate بموافقتك الصريحة لاكتشاف الصوت الاصطناعي، ويُغلق الاتصال فور انتهاء المكالمة.",
                        "Your enrolled voiceprint stays on-device. During calls, live audio is streamed to Modulate with your explicit consent for synthetic-voice detection, and the stream closes when the call ends."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.subtleText
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = tr(lang, "موافقة بث صوت المكالمة إلى Modulate", "Consent to stream call audio to Modulate API"),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = settings.aiConsentGranted,
                        onCheckedChange = onSetAiConsentGranted,
                        modifier = Modifier.testTag("toggle_ai_consent_switch")
                    )
                }
            }
        }

        Button(
            onClick = { showWipeConfirm = true },
            colors = ButtonDefaults.buttonColors(
                containerColor = glass.danger.copy(alpha = 0.20f),
                contentColor = glass.danger
            ),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("delete_all_voice_data_button")
        ) {
            Icon(Icons.Filled.DeleteForever, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(
                text = tr(lang, "حذف جميع البصمات والبيانات الصوتية", "Delete All Voice Data"),
                fontWeight = FontWeight.Bold
            )
        }
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            title = { Text(tr(lang, "حذف جميع البيانات الصوتية؟", "Delete All Voice Data?")) },
            text = {
                Text(
                    tr(
                        lang,
                        "سيتم مسح جميع البصمات الصوتية المحفوظة وسجل المكالمات المحللة من جهازك نهائياً.",
                        "This permanently removes all enrolled local voiceprints and call analysis history from this device."
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteAllVoiceData()
                        showWipeConfirm = false
                    }
                ) {
                    Text(tr(lang, "حذف الكل", "Delete All"), color = glass.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeConfirm = false }) {
                    Text(tr(lang, "إلغاء", "Cancel"))
                }
            }
        )
    }
}

@Composable
private fun SegmentedGlassOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    LiquidGlassPill(
        onClick = onClick,
        accentTint = if (selected) MaterialTheme.colorScheme.primary else null,
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(vertical = 10.dp, horizontal = 8.dp)
        )
    }
}

@Composable
private fun ActionSettingsRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String,
    onClick: () -> Unit,
    testTag: String
) {
    val glass = LocalLiquidGlass.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.subtleText
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        LiquidGlassPill(
            onClick = onClick,
            accentTint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag(testTag)
        ) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}
