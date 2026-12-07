package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.SubscriptionManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import com.example.AmanGraph
import com.example.InCallActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "AmanInCallService"

data class SimAccountOption(
    val handle: PhoneAccountHandle? = null,
    val label: String,
    val carrierName: String = "",
    val numberHint: String = "",
    val slotNumber: Int // 1 for SIM 1, 2 for SIM 2
)

data class SystemCallUiState(
    val hasCall: Boolean = false,
    val phoneNumber: String = "",
    val callerDisplayName: String = "",
    val callState: Int = Call.STATE_DISCONNECTED,
    val isIncoming: Boolean = false,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val isOnHold: Boolean = false,
    val audioRoute: Int = CallAudioState.ROUTE_EARPIECE,
    val supportedRouteMask: Int = CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER,
    val connectedAtMs: Long = 0L,
    val disconnectCauseLabel: String? = null,
    val availableSimAccounts: List<SimAccountOption> = emptyList(),
    val activeSimLabel: String? = null,
    val activeSimSlot: Int? = null,
    val isProtectedContact: Boolean = false,
    val hasEnrolledVoiceprint: Boolean = false,
    val enrolledSampleSec: Int = 0,
    val isRingerSilenced: Boolean = false,
    val pendingOutgoingTimestampMs: Long = 0L
)

object TelecomCallBridge {
    private val _callState = MutableStateFlow(SystemCallUiState())
    val callState: StateFlow<SystemCallUiState> = _callState.asStateFlow()

    @Volatile
    private var activeService: AmanInCallService? = null

    @Volatile
    var currentCall: Call? = null
        private set

    @Volatile
    private var preferredSimHandle: PhoneAccountHandle? = null

    @Volatile
    private var preferredSimSlot: Int? = null

    @Volatile
    private var preferredSimLabel: String? = null

    @Volatile
    private var autoEnableSpeakerOnConnect: Boolean = false

    fun attachService(service: AmanInCallService?) {
        activeService = service
    }

    fun setPreferredSimForNextCall(
        handle: PhoneAccountHandle?,
        slotNumber: Int,
        label: String
    ) {
        preferredSimHandle = handle
        preferredSimSlot = slotNumber
        preferredSimLabel = label
    }

    fun consumePreferredSimForCall(availableHandles: List<PhoneAccountHandle>): Pair<PhoneAccountHandle, String?>? {
        val explicitHandle = preferredSimHandle
        val explicitSlot = preferredSimSlot
        val explicitLabel = preferredSimLabel

        preferredSimHandle = null
        preferredSimSlot = null
        preferredSimLabel = null

        if (explicitHandle != null && availableHandles.any { it == explicitHandle }) {
            return explicitHandle to explicitLabel
        }
        if (explicitSlot != null && explicitSlot >= 1 && explicitSlot <= availableHandles.size) {
            return availableHandles[explicitSlot - 1] to explicitLabel
        }
        return null
    }

    fun consumeAutoSpeakerRequest(): Boolean {
        val req = autoEnableSpeakerOnConnect
        autoEnableSpeakerOnConnect = false
        return req
    }

    /**
     * Immediately prepares the UI state when the user initiates an outgoing call
     * so [InCallActivity] opens instantaneously without waiting for Telecom binding.
     */
    fun prepareOutgoingCallPreview(
        phoneNumber: String,
        displayName: String,
        simLabel: String?,
        simSlot: Int?,
        isProtected: Boolean,
        hasVoiceprint: Boolean,
        enrolledSampleSec: Int
    ) {
        _callState.update {
            SystemCallUiState(
                hasCall = true,
                phoneNumber = phoneNumber,
                callerDisplayName = displayName.ifBlank { phoneNumber },
                callState = Call.STATE_CONNECTING,
                isIncoming = false,
                activeSimLabel = simLabel,
                activeSimSlot = simSlot,
                isProtectedContact = isProtected,
                hasEnrolledVoiceprint = hasVoiceprint,
                enrolledSampleSec = enrolledSampleSec,
                pendingOutgoingTimestampMs = System.currentTimeMillis()
            )
        }
    }

    /**
     * Queries available SIM accounts on the device (SIM 1 & SIM 2) with carrier labels.
     * Always returns at least 2 selectable line options (SIM 1 / SIM 2) so Dual-SIM selection
     * works reliably before and after runtime permission grants.
     */
    @SuppressLint("MissingPermission")
    fun querySimAccounts(context: Context): List<SimAccountOption> {
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        val hasPhoneStatePerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        val handles = if (hasPhoneStatePerm && tm != null) {
            try {
                tm.callCapablePhoneAccounts.orEmpty()
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }

        val subCarriers = mutableMapOf<Int, Pair<String, String>>()
        if (hasPhoneStatePerm) {
            try {
                val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                val subs = sm?.activeSubscriptionInfoList.orEmpty()
                subs.forEach { info ->
                    val slot = info.simSlotIndex + 1
                    val carrier = info.carrierName?.toString()?.trim().orEmpty()
                        .ifBlank { info.displayName?.toString()?.trim().orEmpty() }
                    val num = info.number?.trim().orEmpty()
                    subCarriers[slot] = carrier to num
                }
            } catch (_: Exception) {
            }
        }

        val detected = handles.mapIndexed { idx, handle ->
            val slot = idx + 1
            val account = try {
                tm?.getPhoneAccount(handle)
            } catch (_: Exception) {
                null
            }
            val accountLabel = account?.label?.toString()?.trim().orEmpty()
            val subInfo = subCarriers[slot]
            val carrier = subInfo?.first?.takeIf { it.isNotBlank() }
                ?: accountLabel.takeIf { it.isNotBlank() && !it.equals("SIM $slot", ignoreCase = true) }
                ?: ""
            val numHint = subInfo?.second?.takeIf { it.isNotBlank() }
                ?: account?.address?.schemeSpecificPart?.takeIf { it.isNotBlank() }
                ?: ""
            val fullLabel = if (carrier.isNotBlank()) "SIM $slot • $carrier" else "SIM $slot"
            SimAccountOption(
                handle = handle,
                label = fullLabel,
                carrierName = carrier,
                numberHint = numHint,
                slotNumber = slot
            )
        }

        if (detected.size >= 2) {
            return detected
        }

        val slot1 = detected.firstOrNull { it.slotNumber == 1 } ?: SimAccountOption(
            handle = handles.getOrNull(0),
            label = subCarriers[1]?.first?.takeIf { it.isNotBlank() }?.let { "SIM 1 • $it" } ?: "SIM 1",
            carrierName = subCarriers[1]?.first.orEmpty(),
            numberHint = subCarriers[1]?.second.orEmpty(),
            slotNumber = 1
        )
        val slot2 = detected.firstOrNull { it.slotNumber == 2 } ?: SimAccountOption(
            handle = handles.getOrNull(1),
            label = subCarriers[2]?.first?.takeIf { it.isNotBlank() }?.let { "SIM 2 • $it" } ?: "SIM 2",
            carrierName = subCarriers[2]?.first.orEmpty(),
            numberHint = subCarriers[2]?.second.orEmpty(),
            slotNumber = 2
        )
        return listOf(slot1, slot2)
    }

    fun updateCallSnapshot(
        call: Call?,
        resolvedName: String? = null,
        disconnectLabel: String? = null,
        simAccounts: List<SimAccountOption>? = null,
        activeSimLabel: String? = null,
        activeSimSlot: Int? = null,
        isProtected: Boolean? = null,
        hasVoiceprint: Boolean? = null,
        enrolledSampleSec: Int? = null
    ) {
        currentCall = call
        if (call == null) {
            _callState.value = SystemCallUiState(disconnectCauseLabel = disconnectLabel)
            return
        }
        val state = call.details?.let { call.state } ?: Call.STATE_DISCONNECTED
        val number = call.details?.handle?.schemeSpecificPart.orEmpty()
        val telecomName = call.details?.callerDisplayName.orEmpty()
        val displayName = resolvedName?.takeIf { it.isNotBlank() }
            ?: telecomName.takeIf { it.isNotBlank() }
            ?: _callState.value.callerDisplayName.takeIf { it.isNotBlank() && (_callState.value.phoneNumber == number || number.isBlank()) }
            ?: number

        _callState.update { prev ->
            val connectedTime = when {
                state == Call.STATE_ACTIVE && prev.connectedAtMs == 0L -> System.currentTimeMillis()
                state == Call.STATE_DISCONNECTED -> 0L
                else -> prev.connectedAtMs
            }
            prev.copy(
                hasCall = state != Call.STATE_DISCONNECTED,
                phoneNumber = number.ifBlank { prev.phoneNumber },
                callerDisplayName = displayName,
                callState = state,
                isIncoming = state == Call.STATE_RINGING || (prev.isIncoming && prev.phoneNumber == number),
                isOnHold = state == Call.STATE_HOLDING,
                connectedAtMs = connectedTime,
                disconnectCauseLabel = disconnectLabel,
                availableSimAccounts = simAccounts ?: if (state == Call.STATE_SELECT_PHONE_ACCOUNT) prev.availableSimAccounts else emptyList(),
                activeSimLabel = activeSimLabel ?: prev.activeSimLabel,
                activeSimSlot = activeSimSlot ?: prev.activeSimSlot,
                isProtectedContact = isProtected ?: prev.isProtectedContact,
                hasEnrolledVoiceprint = hasVoiceprint ?: prev.hasEnrolledVoiceprint,
                enrolledSampleSec = enrolledSampleSec ?: prev.enrolledSampleSec,
                pendingOutgoingTimestampMs = if (state == Call.STATE_DISCONNECTED) 0L else prev.pendingOutgoingTimestampMs
            )
        }
    }

    fun selectPhoneAccount(option: SimAccountOption) {
        try {
            val call = currentCall
            val handle = option.handle
            if (call != null && handle != null) {
                call.phoneAccountSelected(handle, false)
            }
            _callState.update {
                it.copy(
                    availableSimAccounts = emptyList(),
                    activeSimLabel = option.label,
                    activeSimSlot = option.slotNumber
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to select phone account", e)
        }
    }

    fun updateAudioState(audioState: CallAudioState?) {
        if (audioState == null) return
        val speaker = audioState.route == CallAudioState.ROUTE_SPEAKER
        _callState.update {
            it.copy(
                isMuted = audioState.isMuted,
                isSpeakerOn = speaker,
                audioRoute = audioState.route,
                supportedRouteMask = audioState.supportedRouteMask
            )
        }
        AmanServiceBridge.activePipeline?.updateSpeakerState(speaker)
    }

    fun answerCall(enableSpeaker: Boolean = false) {
        try {
            if (enableSpeaker) {
                autoEnableSpeakerOnConnect = true
            }
            currentCall?.answer(VideoProfile.STATE_AUDIO_ONLY)
            if (enableSpeaker) {
                setAudioRoute(CallAudioState.ROUTE_SPEAKER)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to answer call", e)
        }
    }

    @SuppressLint("MissingPermission")
    fun silenceRinger(context: Context) {
        try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            tm?.silenceRinger()
        } catch (e: Exception) {
            Log.w(TAG, "silenceRinger failed", e)
        }
        _callState.update { it.copy(isRingerSilenced = true) }
    }

    fun rejectOrDisconnectCall() {
        try {
            val call = currentCall
            if (call == null) {
                _callState.value = SystemCallUiState()
                return
            }
            if (call.state == Call.STATE_RINGING) {
                call.reject(false, null)
            } else {
                call.disconnect()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to reject/disconnect call", e)
            _callState.value = SystemCallUiState()
        }
    }

    fun toggleMute() {
        val next = !_callState.value.isMuted
        try {
            activeService?.setMuted(next)
            _callState.update { it.copy(isMuted = next) }
        } catch (e: Exception) {
            Log.w(TAG, "setMuted failed", e)
        }
    }

    fun toggleSpeaker() {
        val nextSpeaker = !_callState.value.isSpeakerOn
        val targetRoute = if (nextSpeaker) {
            CallAudioState.ROUTE_SPEAKER
        } else {
            val mask = _callState.value.supportedRouteMask
            when {
                (mask and CallAudioState.ROUTE_BLUETOOTH) != 0 -> CallAudioState.ROUTE_BLUETOOTH
                (mask and CallAudioState.ROUTE_WIRED_HEADSET) != 0 -> CallAudioState.ROUTE_WIRED_HEADSET
                else -> CallAudioState.ROUTE_EARPIECE
            }
        }
        setAudioRoute(targetRoute)
    }

    fun setAudioRoute(route: Int) {
        try {
            activeService?.setAudioRoute(route)
            val isSpeaker = route == CallAudioState.ROUTE_SPEAKER
            _callState.update { it.copy(audioRoute = route, isSpeakerOn = isSpeaker) }
            AmanServiceBridge.activePipeline?.updateSpeakerState(isSpeaker)
        } catch (e: Exception) {
            Log.w(TAG, "setAudioRoute failed", e)
        }
    }

    /** Re-requests the speaker only if the real audio route (not our cached state) is not speaker. */
    fun ensureSpeakerRoute() {
        val svc = activeService ?: return
        val route = try {
            @Suppress("DEPRECATION")
            svc.callAudioState?.route
        } catch (e: Exception) {
            null
        }
        if (route != null && route != CallAudioState.ROUTE_SPEAKER) {
            try {
                svc.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
            } catch (e: Exception) {
                Log.w(TAG, "ensureSpeakerRoute failed", e)
            }
        }
    }

    /** The analyzer listens to the handset mic, so the far-end caller must use speakerphone. */
    fun forceAnalysisAudio() {
        try {
            activeService?.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
            val audioManager = activeService?.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
            if (audioManager != null) {
                val max = audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_VOICE_CALL)
                val target = max.coerceAtLeast(1)
                if (audioManager.getStreamVolume(android.media.AudioManager.STREAM_VOICE_CALL) < target) {
                    audioManager.setStreamVolume(
                        android.media.AudioManager.STREAM_VOICE_CALL,
                        target,
                        0
                    )
                }
            }
            _callState.update {
                it.copy(audioRoute = CallAudioState.ROUTE_SPEAKER, isSpeakerOn = true)
            }
            AmanServiceBridge.activePipeline?.updateSpeakerState(true)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to force speakerphone for analysis", e)
        }
    }

    fun toggleHold() {
        try {
            val call = currentCall ?: return
            if (call.state == Call.STATE_HOLDING) {
                call.unhold()
            } else if (call.state == Call.STATE_ACTIVE) {
                call.hold()
            }
        } catch (e: Exception) {
            Log.w(TAG, "toggleHold failed", e)
        }
    }

    fun playDtmf(digit: Char) {
        try {
            currentCall?.playDtmfTone(digit)
            currentCall?.stopDtmfTone()
        } catch (e: Exception) {
            Log.w(TAG, "playDtmf failed", e)
        }
    }
}

class CallActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_ANSWER = "com.example.action.CALL_ANSWER"
        const val ACTION_DECLINE = "com.example.action.CALL_DECLINE"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            ACTION_ANSWER -> TelecomCallBridge.answerCall(enableSpeaker = false)
            ACTION_DECLINE -> TelecomCallBridge.rejectOrDisconnectCall()
        }
    }
}

/**
 * Full-featured Android Default Dialer InCallService:
 * - Handles Dual-SIM `Call.STATE_SELECT_PHONE_ACCOUNT` cleanly (inspecting both `details.extras` and `details.intentExtras`).
 * - Honors the user's chosen SIM slot or displays an in-call Dual-SIM selector card.
 * - Uses silent CallStyle full-screen incoming notification so Telecom's native system ringtone rings clearly.
 * - Automatically starts Aman's live voice-clone analysis pipeline once `Call.STATE_ACTIVE` is reached.
 */
class AmanInCallService : InCallService() {

    companion object {
        private const val INCOMING_CHANNEL_ID = "aman_incoming_call_v2"
        private const val INCOMING_NOTIF_ID = 7002
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var protectionStartedForCurrentCall = false

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            Log.d(TAG, "Call state changed -> $state")
            if (state == Call.STATE_SELECT_PHONE_ACCOUNT) {
                handleSelectPhoneAccount(call)
            } else {
                val (simLabel, simSlot) = resolveActiveSimInfo(call)
                TelecomCallBridge.updateCallSnapshot(
                    call,
                    activeSimLabel = simLabel,
                    activeSimSlot = simSlot
                )
            }
            when (state) {
                Call.STATE_ACTIVE -> {
                    cancelIncomingCallNotification()
                    // Live analysis requires the far-end voice to reach the handset mic.
                    TelecomCallBridge.forceAnalysisAudio()
                    // Telecom often resets the route right after the call turns ACTIVE, so check the
                    // real route a few times and re-request the speaker if it did not stick.
                    serviceScope.launch {
                        repeat(5) {
                            delay(700L)
                            if (call.state != Call.STATE_ACTIVE) return@launch
                            TelecomCallBridge.ensureSpeakerRoute()
                        }
                    }
                    if (TelecomCallBridge.consumeAutoSpeakerRequest()) {
                        TelecomCallBridge.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
                        serviceScope.launch {
                            delay(350L)
                            TelecomCallBridge.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
                        }
                    }
                    startAmanProtectionIfReady(call)
                }
                Call.STATE_DISCONNECTED -> {
                    cancelIncomingCallNotification()
                    stopAmanProtectionAndSave()
                }
            }
        }

        override fun onDetailsChanged(call: Call, details: Call.Details?) {
            val (simLabel, simSlot) = resolveActiveSimInfo(call)
            TelecomCallBridge.updateCallSnapshot(
                call,
                activeSimLabel = simLabel,
                activeSimSlot = simSlot
            )
        }
    }

    private var pill: CallPillOverlay? = null

    override fun onCreate() {
        super.onCreate()
        TelecomCallBridge.attachService(this)
        val overlay = CallPillOverlay(applicationContext)
        pill = overlay
        serviceScope.launch {
            while (true) {
                val live = AmanServiceBridge.activePipeline?.state?.value
                val risk = if (live != null && live.verdictRevealed) live.riskLevel else null
                overlay.update(TelecomCallBridge.callState.value, risk)
                delay(1000L)
            }
        }
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        TelecomCallBridge.updateAudioState(audioState)
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        Log.d(TAG, "onCallAdded state=${call.state}")
        protectionStartedForCurrentCall = false
        call.registerCallback(callCallback)
        TelecomCallBridge.attachService(this)
        TelecomCallBridge.updateAudioState(callAudioState)

        val (initialSimLabel, initialSimSlot) = resolveActiveSimInfo(call)
        if (call.state == Call.STATE_SELECT_PHONE_ACCOUNT) {
            handleSelectPhoneAccount(call)
        } else {
            TelecomCallBridge.updateCallSnapshot(
                call,
                activeSimLabel = initialSimLabel,
                activeSimSlot = initialSimSlot
            )
        }

        val number = call.details?.handle?.schemeSpecificPart.orEmpty()
        serviceScope.launch {
            val graph = AmanGraph.get(applicationContext)
            AmanServiceBridge.activePipeline = graph.pipeline
            val contact = graph.contactsRepo.findByPhoneNumber(number)
            val resolvedName = contact?.displayName
                ?: call.details?.callerDisplayName?.takeIf { it.isNotBlank() }
                ?: number
            val (simLabel, simSlot) = resolveActiveSimInfo(call)
            TelecomCallBridge.updateCallSnapshot(
                call,
                resolvedName = resolvedName,
                activeSimLabel = simLabel,
                activeSimSlot = simSlot,
                isProtected = contact?.isProtected ?: false,
                hasVoiceprint = contact?.hasVoiceprint ?: false,
                enrolledSampleSec = contact?.sampleDurationSec ?: 0
            )

            if (call.state == Call.STATE_RINGING) {
                showFullScreenIncomingCallNotification(resolvedName, number)
            }
            launchFullScreenInCallActivity()

            if (call.state == Call.STATE_ACTIVE) {
                startAmanProtectionIfReady(call)
            }
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(callCallback)
        cancelIncomingCallNotification()
        stopAmanProtectionAndSave()
        TelecomCallBridge.updateCallSnapshot(
            null,
            disconnectLabel = call.details?.disconnectCause?.label?.toString()
        )
    }

    override fun onDestroy() {
        cancelIncomingCallNotification()
        TelecomCallBridge.attachService(null)
        pill?.hide()
        pill = null
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Resolves Dual-SIM `Call.STATE_SELECT_PHONE_ACCOUNT`:
     * 1. If the user explicitly selected SIM 1 or SIM 2 in Aman before placing the call, selects it immediately.
     * 2. If only 1 SIM account is available on the device, selects it automatically.
     * 3. Otherwise exposes SIM 1 & SIM 2 options to [FullScreenInCallScreen] for instant 1-tap selection.
     */
    @SuppressLint("MissingPermission")
    private fun handleSelectPhoneAccount(call: Call) {
        val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        val handles: List<PhoneAccountHandle> = extractAvailableHandles(call, tm)

        if (handles.isEmpty()) {
            TelecomCallBridge.updateCallSnapshot(call)
            return
        }

        // 1. Honor user's pre-selected SIM from Aman Keypad / Dual-SIM dialog
        val preferred = TelecomCallBridge.consumePreferredSimForCall(handles)
        if (preferred != null) {
            val (chosenHandle, chosenLabel) = preferred
            val slot = (handles.indexOfFirst { it == chosenHandle }.takeIf { it >= 0 } ?: 0) + 1
            val label = chosenLabel ?: labelForHandle(tm, chosenHandle, slot)
            Log.d(TAG, "Selecting user-preferred SIM account: $label")
            call.phoneAccountSelected(chosenHandle, false)
            TelecomCallBridge.updateCallSnapshot(call, activeSimLabel = label, activeSimSlot = slot)
            return
        }

        // 2. If only 1 SIM account exists, auto-select it so single-SIM calls never pause
        if (handles.size == 1) {
            val single = handles.first()
            val label = labelForHandle(tm, single, 1)
            Log.d(TAG, "Auto-selecting sole phone account: $label")
            call.phoneAccountSelected(single, false)
            TelecomCallBridge.updateCallSnapshot(call, activeSimLabel = label, activeSimSlot = 1)
            return
        }

        // 3. Multiple SIMs without an explicit choice: present Dual-SIM selector in FullScreenInCallScreen
        val queried = TelecomCallBridge.querySimAccounts(this)
        val options = handles.mapIndexed { idx, handle ->
            val slot = idx + 1
            val matchedInfo = queried.firstOrNull { it.handle == handle } ?: queried.getOrNull(idx)
            SimAccountOption(
                handle = handle,
                label = matchedInfo?.label ?: labelForHandle(tm, handle, slot),
                carrierName = matchedInfo?.carrierName.orEmpty(),
                numberHint = matchedInfo?.numberHint.orEmpty(),
                slotNumber = slot
            )
        }
        TelecomCallBridge.updateCallSnapshot(call, simAccounts = options)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun extractAvailableHandles(call: Call, tm: TelecomManager?): List<PhoneAccountHandle> {
        fun readFromBundle(bundle: Bundle?): List<PhoneAccountHandle>? {
            if (bundle == null) return null
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    bundle.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS, PhoneAccountHandle::class.java)
                } else {
                    bundle.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS)
                }
            } catch (_: Exception) {
                null
            }
        }

        // Check both details.extras (populated by Telecom framework) and details.intentExtras
        val fromDetailsExtras = readFromBundle(call.details?.extras)
        if (!fromDetailsExtras.isNullOrEmpty()) return fromDetailsExtras

        val fromIntentExtras = readFromBundle(call.details?.intentExtras)
        if (!fromIntentExtras.isNullOrEmpty()) return fromIntentExtras

        return try {
            tm?.callCapablePhoneAccounts.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    private fun resolveActiveSimInfo(call: Call): Pair<String?, Int?> {
        val handle = call.details?.accountHandle ?: return null to null
        val tm = getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return null to null
        return try {
            val allHandles = tm.callCapablePhoneAccounts.orEmpty()
            val slot = (allHandles.indexOfFirst { it == handle }.takeIf { it >= 0 } ?: 0) + 1
            val label = labelForHandle(tm, handle, slot)
            label to slot
        } catch (_: Exception) {
            null to null
        }
    }

    @SuppressLint("MissingPermission")
    private fun labelForHandle(tm: TelecomManager?, handle: PhoneAccountHandle, slotNumber: Int): String {
        val raw = try {
            tm?.getPhoneAccount(handle)?.label?.toString()?.trim()
        } catch (_: Exception) {
            null
        }
        return if (!raw.isNullOrBlank() && !raw.equals("SIM $slotNumber", ignoreCase = true)) {
            "SIM $slotNumber • $raw"
        } else {
            "SIM $slotNumber"
        }
    }

    private fun launchFullScreenInCallActivity() {
        val intent = Intent(this, InCallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Direct launch of InCallActivity deferred to full-screen notification", e)
        }
    }

    private fun startAmanProtectionIfReady(call: Call) {
        if (protectionStartedForCurrentCall) return
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) return

        protectionStartedForCurrentCall = true
        val number = call.details?.handle?.schemeSpecificPart.orEmpty()
        serviceScope.launch {
            val graph = AmanGraph.get(applicationContext)
            AmanServiceBridge.activePipeline = graph.pipeline
            if (graph.pipeline.state.value.isActive) return@launch
            // Route first, then retry after Telecom applies the route on devices
            // that switch audio a little after the call becomes ACTIVE.
            TelecomCallBridge.forceAnalysisAudio()
            delay(250L)
            TelecomCallBridge.forceAnalysisAudio()
            val matched = graph.contactsRepo.findByPhoneNumber(number)
            val settings = graph.settingsRepo.settingsFlow.first()
            val name = matched?.displayName
                ?: call.details?.callerDisplayName?.takeIf { it.isNotBlank() }
                ?: number
            graph.pipeline.startSession(
                contactName = name,
                phoneNumber = matched?.phoneNumber ?: number,
                voiceprint = matched?.voiceprint,
                isDemo = false,
                settings = settings
            )
            graph.pipeline.updateSpeakerState(TelecomCallBridge.callState.value.isSpeakerOn)
            CallProtectionService.start(applicationContext, name)
        }
    }

    private fun stopAmanProtectionAndSave() {
        if (!protectionStartedForCurrentCall) return
        protectionStartedForCurrentCall = false
        CallProtectionService.stop(applicationContext)
        serviceScope.launch {
            val graph = AmanGraph.get(applicationContext)
            graph.pipeline.stopSessionAndSave()
        }
    }

    private fun showFullScreenIncomingCallNotification(callerName: String, number: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                INCOMING_CHANNEL_ID,
                "مكالمات أمان الواردة",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "شاشة المكالمة الواردة الكاملة"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }

        val fullScreenIntent = Intent(this, InCallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val fullScreenPending = PendingIntent.getActivity(
            this,
            101,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val answerPending = PendingIntent.getBroadcast(
            this,
            102,
            Intent(this, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_ANSWER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val declinePending = PendingIntent.getBroadcast(
            this,
            103,
            Intent(this, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_DECLINE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val callerPerson = Person.Builder()
            .setName(callerName.ifBlank { number.ifBlank { "مكالمة واردة" } })
            .setImportant(true)
            .build()

        val notification = NotificationCompat.Builder(this, INCOMING_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setSilent(true)
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    callerPerson,
                    declinePending,
                    answerPending
                )
            )
            .setFullScreenIntent(fullScreenPending, true)
            .build()

        try {
            nm.notify(INCOMING_NOTIF_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "POST_NOTIFICATIONS not granted for full-screen incoming call alert", e)
        }
    }

    private fun cancelIncomingCallNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(INCOMING_NOTIF_ID)
    }
}
