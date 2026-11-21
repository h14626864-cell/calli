package com.example.ui.screens

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.TelecomManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.model.AmanSettings
import com.example.model.DeviceContact
import com.example.model.LiveCallUiState
import com.example.model.MicTestStatus
import com.example.model.SimSelectionMode
import com.example.service.SimAccountOption
import com.example.ui.components.FloatingMiniCallStatusPill
import com.example.ui.components.LiquidGlassCircleButton
import com.example.ui.components.LiquidGlassPill
import com.example.ui.i18n.LocalAppLanguage
import com.example.ui.i18n.tr
import com.example.ui.theme.AmanSafeGreen
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

private data class DialKey(val digit: String, val letters: String)

private val DIAL_ROWS = listOf(
    listOf(DialKey("1", ""), DialKey("2", "ABC"), DialKey("3", "DEF")),
    listOf(DialKey("4", "GHI"), DialKey("5", "JKL"), DialKey("6", "MNO")),
    listOf(DialKey("7", "PQRS"), DialKey("8", "TUV"), DialKey("9", "WXYZ")),
    listOf(DialKey("*", ""), DialKey("0", "+"), DialKey("#", ""))
)

/**
 * Clean, authentic native Phone Keypad on pure OLED black.
 * Includes a native Dual-SIM line switcher bar (SIM 1 / SIM 2 / Ask every time),
 * open floating digits, classic circular matte-charcoal keys, and solid iOS green call button.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KeypadScreen(
    number: String,
    matchedContact: DeviceContact?,
    settings: AmanSettings,
    liveCallState: LiveCallUiState,
    isDefaultDialer: Boolean,
    simAccounts: List<SimAccountOption>,
    simSelectionMode: SimSelectionMode,
    onSelectSimMode: (SimSelectionMode) -> Unit,
    onRefreshDefaultDialer: () -> Unit,
    onDigitClick: (String) -> Unit,
    onBackspace: () -> Unit,
    onClearNumber: () -> Unit,
    onPlaceCall: (String) -> Unit,
    onStartLiveMonitor: () -> Unit,
    onOpenActiveCall: () -> Unit,
    onOpenDemoMode: () -> Unit,
    onOpenMicTest: () -> Unit,
    onDismissFirstRunBanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    val currentNumber by rememberUpdatedState(number)
    val currentOnPlaceCall by rememberUpdatedState(onPlaceCall)
    val currentOnRefreshDialer by rememberUpdatedState(onRefreshDefaultDialer)

    val callAndMicLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        currentOnRefreshDialer()
        currentOnPlaceCall(currentNumber)
    }

    val micOnlyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartLiveMonitor()
    }

    val defaultDialerLauncher = rememberLauncherForActivityResult(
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
                    defaultDialerLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER))
                }
            } else {
                @Suppress("DEPRECATION")
                val intent = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).putExtra(
                    TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME,
                    context.packageName
                )
                defaultDialerLauncher.launch(intent)
            }
        } catch (_: Exception) {
            onRefreshDefaultDialer()
        }
    }

    val dialerPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        launchDialerRoleRequest()
    }

    val sim1Option = simAccounts.firstOrNull { it.slotNumber == 1 }
    val sim2Option = simAccounts.firstOrNull { it.slotNumber == 2 }
    val sim1Title = sim1Option?.carrierName?.takeIf { it.isNotBlank() }?.let {
        tr(lang, "خط ١ • $it", "SIM 1 • $it")
    } ?: tr(lang, "الخط ١ (SIM 1)", "SIM 1")
    val sim2Title = sim2Option?.carrierName?.takeIf { it.isNotBlank() }?.let {
        tr(lang, "خط ٢ • $it", "SIM 2 • $it")
    } ?: tr(lang, "الخط ٢ (SIM 2)", "SIM 2")

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp)
            .padding(top = 8.dp, bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Minimal Top Utility Bar (discreet default-dialer chip + quiet tool icons)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (!isDefaultDialer) {
                LiquidGlassPill(
                    onClick = {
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
                    },
                    modifier = Modifier.testTag("set_default_dialer_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PhoneInTalk,
                            contentDescription = null,
                            tint = AmanSafeGreen,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = tr(lang, "تعيين كهاتف أساسي", "Set as Default Phone"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            } else {
                Spacer(Modifier.width(4.dp))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    IconButton(
                        onClick = onOpenMicTest,
                        modifier = Modifier.testTag("open_mic_test_icon")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Mic,
                            contentDescription = tr(lang, "اختبار الميكروفون", "Mic test"),
                            tint = glass.subtleText,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    if (settings.micTestStatus == MicTestStatus.UNKNOWN) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 10.dp, end = 10.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(glass.suspicious)
                        )
                    }
                }

                IconButton(
                    onClick = onOpenDemoMode,
                    modifier = Modifier.testTag("open_demo_mode_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Science,
                        contentDescription = tr(lang, "الوضع التجريبي", "Demo mode"),
                        tint = glass.subtleText,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }

        // Return to active call bar (only while a call is running)
        AnimatedVisibility(visible = liveCallState.isActive) {
            FloatingMiniCallStatusPill(
                riskLevel = liveCallState.riskLevel,
                amplitudes = liveCallState.liveAmplitudes,
                onClick = onOpenActiveCall,
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .padding(top = 8.dp)
            )
        }

        Spacer(Modifier.weight(1f))

        // Open Floating Number Display directly on OLED black
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp)
                .height(78.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    text = number,
                    style = MaterialTheme.typography.displayLarge.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = when {
                            number.length > 14 -> 26.sp
                            number.length > 11 -> 32.sp
                            else -> 38.sp
                        },
                        letterSpacing = 1.sp
                    ),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialpad_number_display")
                )
            }

            AnimatedVisibility(
                visible = matchedContact != null,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                matchedContact?.let { contact ->
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (contact.hasVoiceprint) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(AmanSafeGreen)
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = contact.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = glass.subtleText
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Classic 3x4 Circular Native Keypad
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(
                modifier = Modifier.widthIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                DIAL_ROWS.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        row.forEach { key ->
                            LiquidGlassCircleButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onDigitClick(key.digit)
                                },
                                size = 74.dp,
                                modifier = Modifier
                                    .testTag("dial_key_${key.digit}")
                                    .combinedClickable(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onDigitClick(key.digit)
                                        },
                                        onLongClick = {
                                            if (key.digit == "0") {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onDigitClick("+")
                                            }
                                        }
                                    )
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = key.digit,
                                        style = MaterialTheme.typography.headlineMedium.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontWeight = FontWeight.Normal,
                                            fontSize = 29.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (key.letters.isNotEmpty()) {
                                        Text(
                                            text = key.letters,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                letterSpacing = 1.6.sp,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Medium
                                            ),
                                            color = glass.subtleText
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Native Dual-SIM Line Selector Strip (SIM 1 | SIM 2 | Ask Every Time)
        DualSimSelectorStrip(
            sim1Title = sim1Title,
            sim2Title = sim2Title,
            selectedMode = simSelectionMode,
            onSelectMode = { mode ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSelectSimMode(mode)
            },
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 320.dp)
        )

        Spacer(Modifier.height(14.dp))

        // Bottom Call Action Row (Monochrome Monitor | Solid iOS Green Call | Backspace)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 300.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .clickable {
                        val hasMic = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            onStartLiveMonitor()
                        } else {
                            micOnlyLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                    .testTag("protect_live_call_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Shield,
                    contentDescription = tr(lang, "حماية مكالمة جارية", "Monitor ongoing call"),
                    tint = glass.subtleText,
                    modifier = Modifier.size(23.dp)
                )
            }

            // Solid Authentic iOS Call Green Button
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(AmanSafeGreen)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val requiredPerms = buildList {
                            add(Manifest.permission.CALL_PHONE)
                            add(Manifest.permission.READ_PHONE_STATE)
                            add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        val allCallPermsGranted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CALL_PHONE
                        ) == PackageManager.PERMISSION_GRANTED &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.READ_PHONE_STATE
                            ) == PackageManager.PERMISSION_GRANTED

                        if (allCallPermsGranted) {
                            currentOnPlaceCall(currentNumber)
                        } else {
                            callAndMicLauncher.launch(requiredPerms.toTypedArray())
                        }
                    }
                    .testTag("dial_call_button"),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Filled.Call,
                        contentDescription = tr(lang, "اتصال", "Call"),
                        tint = Color.White,
                        modifier = Modifier.size(30.dp)
                    )
                    if (simSelectionMode != SimSelectionMode.ASK_EVERY_TIME) {
                        Text(
                            text = if (simSelectionMode == SimSelectionMode.SIM_1) "SIM 1" else "SIM 2",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = Color.White.copy(alpha = 0.92f)
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .combinedClickable(
                        enabled = number.isNotEmpty(),
                        onClick = onBackspace,
                        onLongClick = onClearNumber
                    )
                    .testTag("dial_backspace_button"),
                contentAlignment = Alignment.Center
            ) {
                if (number.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Backspace,
                        contentDescription = tr(lang, "مسح", "Backspace"),
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                        modifier = Modifier.size(23.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun DualSimSelectorStrip(
    sim1Title: String,
    sim2Title: String,
    selectedMode: SimSelectionMode,
    onSelectMode: (SimSelectionMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = LocalAppLanguage.current
    val glass = LocalLiquidGlass.current

    val items = listOf(
        Triple(SimSelectionMode.SIM_1, sim1Title, "sim_mode_1"),
        Triple(SimSelectionMode.SIM_2, sim2Title, "sim_mode_2"),
        Triple(
            SimSelectionMode.ASK_EVERY_TIME,
            tr(lang, "سؤال دائماً", "Ask"),
            "sim_mode_ask"
        )
    )

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (glass.isDark) Color(0xFF18181B) else Color(0xFFE6E6EC))
            .border(
                width = 0.6.dp,
                color = if (glass.isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f),
                shape = RoundedCornerShape(999.dp)
            )
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (mode, title, tag) ->
            val selected = selectedMode == mode
            val bgColor = when {
                selected && glass.isDark -> Color(0xFF2C2C31)
                selected && !glass.isDark -> Color.White
                else -> Color.Transparent
            }
            val textColor = when {
                selected -> MaterialTheme.colorScheme.onSurface
                else -> glass.subtleText
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(bgColor)
                    .clickable { onSelectMode(mode) }
                    .padding(vertical = 7.dp, horizontal = 6.dp)
                    .testTag(tag),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (mode != SimSelectionMode.ASK_EVERY_TIME) {
                        Icon(
                            imageVector = Icons.Filled.SimCard,
                            contentDescription = null,
                            tint = if (selected) AmanSafeGreen else glass.subtleText,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 11.sp
                        ),
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
