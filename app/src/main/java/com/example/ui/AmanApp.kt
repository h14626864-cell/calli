package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Dialpad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Dialpad
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.AppLanguage
import com.example.service.SimAccountOption
import com.example.ui.components.LiquidAuroraBackground
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassPill
import com.example.ui.components.riskColorFor
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.tr
import com.example.ui.screens.ActiveCallScreen
import com.example.ui.screens.ContactsScreen
import com.example.ui.screens.DemoModeScreen
import com.example.ui.screens.KeypadScreen
import com.example.ui.screens.MicTestScreen
import com.example.ui.screens.RecentsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SimOptionRowCard
import com.example.ui.screens.TestLabScreen
import com.example.ui.screens.VoiceEnrollmentScreen
import com.example.ui.theme.AmanSafeGreen
import com.example.ui.theme.AmanTheme
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import com.example.viewmodel.AmanViewModel
import kotlinx.coroutines.delay

enum class MainTab { KEYPAD, CONTACTS, RECENTS, SETTINGS }
enum class OverlayScreen { NONE, ACTIVE_CALL, ENROLLMENT, DEMO_MODE, MIC_TEST, TEST_LAB }

@Composable
fun AmanApp(
    viewModel: AmanViewModel,
    initialOpenActiveCall: Boolean = false,
    initialDialNumber: String? = null
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val recents by viewModel.recents.collectAsStateWithLifecycle()
    val testLabClips by viewModel.testLabClips.collectAsStateWithLifecycle()
    val liveCallState by viewModel.liveCallState.collectAsStateWithLifecycle()
    val dialpadNumber by viewModel.dialpadNumber.collectAsStateWithLifecycle()
    val matchedContact by viewModel.matchedDialpadContact.collectAsStateWithLifecycle()
    val enrollmentState by viewModel.enrollmentState.collectAsStateWithLifecycle()
    val micTestState by viewModel.micTestState.collectAsStateWithLifecycle()
    val demoState by viewModel.demoState.collectAsStateWithLifecycle()
    val testLabState by viewModel.testLabState.collectAsStateWithLifecycle()
    val toastMsg by viewModel.toastMessage.collectAsStateWithLifecycle()
    val isDefaultDialer by viewModel.isDefaultDialer.collectAsStateWithLifecycle()
    val simAccounts by viewModel.simAccounts.collectAsStateWithLifecycle()
    val simSelectionMode by viewModel.simSelectionMode.collectAsStateWithLifecycle()
    val pendingSimCallNumber by viewModel.pendingSimPickerCallNumber.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshDefaultDialerStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var currentTab by rememberSaveable { mutableStateOf(MainTab.KEYPAD) }
    var overlayScreen by rememberSaveable {
        mutableStateOf(if (initialOpenActiveCall) OverlayScreen.ACTIVE_CALL else OverlayScreen.NONE)
    }

    val context = LocalContext.current
    var pendingPermissionNumber by remember { mutableStateOf<String?>(null) }

    val callPermsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshDefaultDialerStatus()
        val numToCall = pendingPermissionNumber
        pendingPermissionNumber = null
        if (!numToCall.isNullOrBlank()) {
            viewModel.requestOutgoingCall(
                context = context,
                rawNumber = numToCall,
                onNeedActiveCallOverlay = { overlayScreen = OverlayScreen.ACTIVE_CALL }
            )
        }
    }

    fun askOverlayOnce() {
        val prefs = context.getSharedPreferences("aman_prefs", android.content.Context.MODE_PRIVATE)
        if (!android.provider.Settings.canDrawOverlays(context) && !prefs.getBoolean("overlay_asked", false)) {
            prefs.edit().putBoolean("overlay_asked", true).apply()
            try {
                context.startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + context.packageName)
                    )
                )
            } catch (_: Exception) {
            }
        }
    }

    val startupContactsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshContacts()
        askOverlayOnce()
    }

    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            startupContactsLauncher.launch(Manifest.permission.READ_CONTACTS)
        } else {
            viewModel.refreshContacts()
            askOverlayOnce()
        }
    }

    fun initiateCallWithPermissions(rawNumber: String) {
        val hasPerms = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_PHONE_STATE
            ) == PackageManager.PERMISSION_GRANTED

        if (hasPerms || rawNumber.isBlank()) {
            viewModel.requestOutgoingCall(
                context = context,
                rawNumber = rawNumber,
                onNeedActiveCallOverlay = { overlayScreen = OverlayScreen.ACTIVE_CALL }
            )
        } else {
            pendingPermissionNumber = rawNumber
            val perms = buildList {
                add(Manifest.permission.CALL_PHONE)
                add(Manifest.permission.READ_PHONE_STATE)
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            callPermsLauncher.launch(perms.toTypedArray())
        }
    }

    LaunchedEffect(initialDialNumber) {
        if (!initialDialNumber.isNullOrBlank()) {
            viewModel.setDialpadNumber(initialDialNumber)
        }
    }

    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(3200L)
            viewModel.clearToast()
        }
    }

    AmanTheme(
        themeMode = settings.themeMode,
        language = settings.language
    ) {
        val lang = LocalAppLanguage.current
        val auroraAccent = if (overlayScreen == OverlayScreen.ACTIVE_CALL &&
            liveCallState.isActive &&
            liveCallState.verdictRevealed &&
            (liveCallState.riskLevel == com.example.model.RiskLevel.SUSPICIOUS ||
                liveCallState.riskLevel == com.example.model.RiskLevel.DANGER)
        ) {
            riskColorFor(liveCallState.riskLevel)
        } else {
            null
        }

        LiquidAuroraBackground(accentOverride = auroraAccent) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
            ) {
                when (overlayScreen) {
                    OverlayScreen.ACTIVE_CALL -> {
                        ActiveCallScreen(
                            state = liveCallState,
                            familySafeWord = settings.familySafeWord,
                            liveNotesEnabled = settings.liveNotesEnabled,
                            onToggleSpeaker = { viewModel.toggleSpeakerphone() },
                            onEndAndSave = {
                                viewModel.stopLiveCallProtection()
                                overlayScreen = OverlayScreen.NONE
                                currentTab = MainTab.RECENTS
                            },
                            onCallBackSavedNumber = {
                                val savedNum = liveCallState.phoneNumber
                                viewModel.stopLiveCallProtection()
                                overlayScreen = OverlayScreen.NONE
                                if (savedNum.isNotBlank()) {
                                    initiateCallWithPermissions(savedNum)
                                }
                            },
                            onMinimize = { overlayScreen = OverlayScreen.NONE },
                            modifier = Modifier.navigationBarsPadding()
                        )
                    }

                    OverlayScreen.ENROLLMENT -> {
                        VoiceEnrollmentScreen(
                            state = enrollmentState,
                            onStartRecording = { viewModel.startEnrollmentRecording() },
                            onFinishEarly = { viewModel.finishEnrollmentEarly() },
                            onBack = {
                                viewModel.cancelEnrollmentRecording()
                                overlayScreen = OverlayScreen.NONE
                            },
                            modifier = Modifier.navigationBarsPadding()
                        )
                    }

                    OverlayScreen.DEMO_MODE -> {
                        DemoModeScreen(
                            state = demoState,
                            onPickRealAudio = { viewModel.loadDemoRealAudio(it) },
                            onPickSuspectAudio = { viewModel.loadDemoSuspectAudio(it) },
                            onRecordRealSample = { viewModel.recordDemoSample(isRealSlot = true) },
                            onRecordSuspectSample = { viewModel.recordDemoSample(isRealSlot = false) },
                            onStopRecording = { viewModel.stopDemoRecording() },
                            onSetFastReplay = { viewModel.setDemoFastReplay(it) },
                            onStartReplay = {
                                viewModel.startDemoReplay {
                                    overlayScreen = OverlayScreen.ACTIVE_CALL
                                }
                            },
                            onBack = { overlayScreen = OverlayScreen.NONE },
                            modifier = Modifier.navigationBarsPadding()
                        )
                    }

                    OverlayScreen.MIC_TEST -> {
                        MicTestScreen(
                            state = micTestState,
                            savedStatus = settings.micTestStatus,
                            onRunTest = { viewModel.runMicTest() },
                            onBack = { overlayScreen = OverlayScreen.NONE },
                            modifier = Modifier.navigationBarsPadding()
                        )
                    }

                    OverlayScreen.TEST_LAB -> {
                        TestLabScreen(
                            state = testLabState,
                            clips = testLabClips,
                            calibratedThreshold = settings.antiSpoofThreshold,
                            onSetDurationSec = { viewModel.setTestLabDurationSec(it) },
                            onStartRecording = { viewModel.startTestLabRecording() },
                            onStopRecording = { viewModel.stopTestLabRecording() },
                            onSelectPendingClass = { viewModel.selectPendingTestLabClass(it) },
                            onUpdateToolOrPhoneNote = { viewModel.updatePendingTestLabToolNote(it) },
                            onSaveRecordedClip = { viewModel.savePendingTestLabClip() },
                            onDiscardPendingClip = { viewModel.discardPendingTestLabClip() },
                            onDeleteClip = { viewModel.deleteTestLabClip(it) },
                            onExportDataset = { viewModel.exportTestLabDataset() },
                            onImportOnnxModel = { viewModel.importAntiSpoofOnnxModel(it) },
                            onRescoreAllClips = { viewModel.rescoreAllTestLabClips() },
                            onApplyThreshold = { viewModel.saveCalibratedThreshold(it) },
                            onClearThreshold = { viewModel.clearCalibratedThreshold() },
                            onBack = {
                                viewModel.stopTestLabRecording()
                                overlayScreen = OverlayScreen.NONE
                            },
                            modifier = Modifier.navigationBarsPadding()
                        )
                    }

                    OverlayScreen.NONE -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            when (currentTab) {
                                MainTab.KEYPAD -> KeypadScreen(
                                    number = dialpadNumber,
                                    matchedContact = matchedContact,
                                    settings = settings,
                                    liveCallState = liveCallState,
                                    isDefaultDialer = isDefaultDialer,
                                    simAccounts = simAccounts,
                                    simSelectionMode = simSelectionMode,
                                    onSelectSimMode = { viewModel.setSimSelectionMode(it) },
                                    onRefreshDefaultDialer = { viewModel.refreshDefaultDialerStatus() },
                                    onDigitClick = { viewModel.appendDigit(it) },
                                    onBackspace = { viewModel.backspaceDigit() },
                                    onClearNumber = { viewModel.clearDialpad() },
                                    onPlaceCall = { num -> initiateCallWithPermissions(num) },
                                    onStartLiveMonitor = {
                                        viewModel.startLiveCallProtection(dialpadNumber, matchedContact)
                                        overlayScreen = OverlayScreen.ACTIVE_CALL
                                    },
                                    onOpenActiveCall = { overlayScreen = OverlayScreen.ACTIVE_CALL },
                                    onOpenDemoMode = { overlayScreen = OverlayScreen.DEMO_MODE },
                                    onOpenMicTest = { overlayScreen = OverlayScreen.MIC_TEST },
                                    onDismissFirstRunBanner = { viewModel.dismissFirstRunBanner() }
                                )

                                MainTab.CONTACTS -> ContactsScreen(
                                    contacts = contacts,
                                    hasContactsPermission = viewModel.hasContactsPermission(),
                                    onRefreshContacts = { viewModel.refreshContacts() },
                                    onToggleProtect = { viewModel.toggleProtectContact(it) },
                                    onEnrollVoice = { contact ->
                                        viewModel.beginEnrollmentFor(contact)
                                        overlayScreen = OverlayScreen.ENROLLMENT
                                    },
                                    onDeleteVoiceprint = { viewModel.deleteContactVoiceprint(it) },
                                    onCallContact = { contact ->
                                        viewModel.setDialpadNumber(contact.phoneNumber)
                                        initiateCallWithPermissions(contact.phoneNumber)
                                    },
                                    onAddManualContact = { name, phone ->
                                        viewModel.addManualContact(name, phone)
                                    }
                                )

                                MainTab.RECENTS -> RecentsScreen(
                                    recents = recents,
                                    onCallBack = { phone ->
                                        if (phone.isNotBlank()) {
                                            viewModel.setDialpadNumber(phone)
                                            initiateCallWithPermissions(phone)
                                        }
                                    },
                                    onDeleteRecord = { viewModel.deleteCallRecord(it) },
                                    onOpenDemoMode = { overlayScreen = OverlayScreen.DEMO_MODE }
                                )

                                MainTab.SETTINGS -> SettingsScreen(
                                    settings = settings,
                                    isDefaultDialer = isDefaultDialer,
                                    onRefreshDefaultDialer = { viewModel.refreshDefaultDialerStatus() },
                                    denoiserEngine = viewModel.denoiserEngineInfo,
                                    verifierEngine = viewModel.verifierEngineInfo,
                                    antiSpoofEngine = viewModel.antiSpoofEngineInfo,
                                    onSetLanguage = { viewModel.setLanguage(it) },
                                    onSetThemeMode = { viewModel.setThemeMode(it) },
                                    onSetFamilySafeWord = { viewModel.setFamilySafeWord(it) },
                                    onSetSensitivity = { viewModel.setSensitivity(it) },
                                    onSetLiveNotesEnabled = { viewModel.setLiveNotesEnabled(it) },
                                    onSetAiConsentGranted = { viewModel.setAiConsentGranted(it) },
                                    onOpenMicTest = { overlayScreen = OverlayScreen.MIC_TEST },
                                    onOpenDemoMode = { overlayScreen = OverlayScreen.DEMO_MODE },
                                    onOpenTestLab = { overlayScreen = OverlayScreen.TEST_LAB },
                                    onDeleteAllVoiceData = { viewModel.deleteAllVoiceData() }
                                )
                            }

                            // Floating Apple Liquid Glass Bottom Navigation Bar
                            LiquidGlassBottomNavBar(
                                currentTab = currentTab,
                                onSelectTab = { currentTab = it },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }
                    }
                }

                // Dual-SIM Selection Modal Overlay when Calling in "Ask Every Time" mode
                AnimatedVisibility(
                    visible = pendingSimCallNumber != null,
                    enter = fadeIn() + slideInVertically { it / 3 },
                    exit = fadeOut() + slideOutVertically { it / 3 }
                ) {
                    pendingSimCallNumber?.let { targetNumber ->
                        DualSimCallChooserOverlay(
                            phoneNumber = targetNumber,
                            simAccounts = simAccounts,
                            onSelectSim = { sim, rememberChoice ->
                                viewModel.confirmSimAndPlaceCall(
                                    context = context,
                                    simOption = sim,
                                    rememberChoice = rememberChoice,
                                    onNeedActiveCallOverlay = { overlayScreen = OverlayScreen.ACTIVE_CALL }
                                )
                            },
                            onDismiss = { viewModel.dismissSimPickerDialog() }
                        )
                    }
                }

                // Floating Frosted Toast Notification
                AnimatedVisibility(
                    visible = toastMsg != null,
                    enter = fadeIn() + slideInVertically { -it },
                    exit = fadeOut() + slideOutVertically { -it },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp, start = 20.dp, end = 20.dp)
                ) {
                    toastMsg?.let { (ar, en) ->
                        LiquidGlassCard(
                            cornerRadius = 20.dp,
                            accentTint = MaterialTheme.colorScheme.primary,
                            strong = true
                        ) {
                            Text(
                                text = if (lang == AppLanguage.AR) ar else en,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DualSimCallChooserOverlay(
    phoneNumber: String,
    simAccounts: List<SimAccountOption>,
    onSelectSim: (SimAccountOption, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current
    var rememberSimChoice by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 20.dp, vertical = 28.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        LiquidGlassCard(
            cornerRadius = 28.dp,
            strong = true,
            onClick = {}, // Consume clicks inside card
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .navigationBarsPadding()
                .testTag("dual_sim_chooser_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = tr(lang, "اختر خط الاتصال", "Choose SIM Line"),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = phoneNumber,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = glass.subtleText
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = tr(lang, "إغلاق", "Cancel"),
                            tint = glass.subtleText
                        )
                    }
                }

                simAccounts.forEach { sim ->
                    SimOptionRowCard(
                        sim = sim,
                        onClick = { onSelectSim(sim, rememberSimChoice) }
                    )
                }

                // Remember choice toggle row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { rememberSimChoice = !rememberSimChoice }
                        .padding(vertical = 4.dp)
                        .testTag("remember_sim_choice_toggle"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (rememberSimChoice) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                        contentDescription = null,
                        tint = if (rememberSimChoice) AmanSafeGreen else glass.subtleText,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = tr(
                            lang,
                            "استخدام هذا الخط دائماً بدون سؤال",
                            "Always use selected SIM without asking"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

private data class NavItemSpec(
    val tab: MainTab,
    val labelAr: String,
    val labelEn: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

@Composable
private fun LiquidGlassBottomNavBar(
    currentTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current

    val items = listOf(
        NavItemSpec(MainTab.KEYPAD, "لوحة الأرقام", "Keypad", Icons.Filled.Dialpad, Icons.Outlined.Dialpad, "nav_keypad"),
        NavItemSpec(MainTab.CONTACTS, "جهات الاتصال", "Contacts", Icons.Filled.Contacts, Icons.Outlined.Contacts, "nav_contacts"),
        NavItemSpec(MainTab.RECENTS, "الأخيرة", "Recents", Icons.Filled.History, Icons.Outlined.History, "nav_recents"),
        NavItemSpec(MainTab.SETTINGS, "الإعدادات", "Settings", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
    )

    LiquidGlassPill(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 460.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val selected = currentTab == item.tab
                val activeTint = MaterialTheme.colorScheme.onSurface
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectTab(item.tab) }
                        .padding(vertical = 6.dp)
                        .testTag(item.tag),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                            contentDescription = tr(lang, item.labelAr, item.labelEn),
                            tint = if (selected) activeTint else glass.subtleText,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = tr(lang, item.labelAr, item.labelEn),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (selected) activeTint else glass.subtleText,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
