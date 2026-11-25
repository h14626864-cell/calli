package com.example

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.AmanSettings
import com.example.service.TelecomCallBridge
import com.example.ui.screens.FullScreenInCallScreen
import com.example.ui.theme.AmanTheme
import kotlinx.coroutines.delay

/**
 * Dedicated full-screen native In-Call Activity rendered by Aman when set as the system
 * Default Phone / Dialer app. Displays over the lock screen and turns the screen on
 * automatically for incoming and outgoing calls.
 */
class InCallActivity : ComponentActivity() {

    override fun onStart() {
        super.onStart()
        com.example.service.AppVisibility.visibleActivities++
    }

    override fun onStop() {
        super.onStop()
        com.example.service.AppVisibility.visibleActivities =
            (com.example.service.AppVisibility.visibleActivities - 1).coerceAtLeast(0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)


        configureLockScreenDisplay()
        enableEdgeToEdge()

        val graph = AmanGraph.get(this)

        setContent {
            val settings by graph.settingsRepo.settingsFlow
                .collectAsStateWithLifecycle(initialValue = AmanSettings())
            val systemCall by TelecomCallBridge.callState.collectAsStateWithLifecycle()
            val liveAnalysis by graph.pipeline.state.collectAsStateWithLifecycle()

            // Auto-close InCallActivity smoothly after Telecom call disconnects,
            // while respecting newly placed outgoing calls waiting for Telecom binding.
            LaunchedEffect(systemCall.hasCall, systemCall.pendingOutgoingTimestampMs, liveAnalysis.isActive) {
                if (!systemCall.hasCall && !liveAnalysis.isActive) {
                    val elapsedSincePlace = System.currentTimeMillis() - systemCall.pendingOutgoingTimestampMs
                    val waitMs = if (systemCall.pendingOutgoingTimestampMs > 0L && elapsedSincePlace < 4500L) {
                        (4500L - elapsedSincePlace).coerceAtLeast(1500L)
                    } else {
                        1400L
                    }
                    delay(waitMs)
                    val latest = TelecomCallBridge.callState.value
                    val stillPending = latest.pendingOutgoingTimestampMs > 0L &&
                        (System.currentTimeMillis() - latest.pendingOutgoingTimestampMs) < 4200L
                    if (!latest.hasCall && !stillPending && !graph.pipeline.state.value.isActive) {
                        finish()
                    }
                }
            }

            AmanTheme(
                themeMode = settings.themeMode,
                language = settings.language
            ) {
                FullScreenInCallScreen(
                    systemCall = systemCall,
                    liveState = liveAnalysis,
                    familySafeWord = settings.familySafeWord,
                    liveNotesEnabled = settings.liveNotesEnabled,
                    onSelectSim = { option ->
                        TelecomCallBridge.selectPhoneAccount(option)
                    },
                    onAnswer = { enableSpeaker ->
                        TelecomCallBridge.answerCall(enableSpeaker = enableSpeaker)
                    },
                    onSilenceRinger = {
                        TelecomCallBridge.silenceRinger(this@InCallActivity)
                    },
                    onQuickSmsReply = { phone, message ->
                        TelecomCallBridge.rejectOrDisconnectCall()
                        launchQuickSms(phone, message)
                    },
                    onDeclineOrHangUp = { TelecomCallBridge.rejectOrDisconnectCall() },
                    onToggleMute = { TelecomCallBridge.toggleMute() },
                    onToggleSpeaker = { TelecomCallBridge.toggleSpeaker() },
                    onToggleHold = { TelecomCallBridge.toggleHold() },
                    onDtmfDigit = { TelecomCallBridge.playDtmf(it) },
                    onDismissAfterEnd = { finish() }
                )
            }
        }
    }

    private fun launchQuickSms(phone: String, message: String) {
        if (phone.isBlank()) return
        try {
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(smsIntent)
        } catch (_: Exception) {
        }
    }

    private fun configureLockScreenDisplay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
