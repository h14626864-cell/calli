package com.example.viewmodel

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AmanGraph
import com.example.audio.AudioFileDecoder
import com.example.audio.MicCaptureController
import com.example.data.TestLabClipEntity
import com.example.data.TestLabStorage
import com.example.ml.AntiSpoofConfig
import com.example.ml.AntiSpoofDetector
import com.example.ml.AudioDenoiser
import com.example.ml.SpeakerVerifier
import com.example.model.AmanSettings
import com.example.model.AppLanguage
import com.example.model.CallSummaryRecord
import com.example.model.DeviceContact
import com.example.model.LiveCallUiState
import com.example.model.MicTestStatus
import com.example.model.SensitivityLevel
import com.example.model.SimSelectionMode
import com.example.model.TestLabClip
import com.example.model.ThemeMode
import com.example.model.VoiceprintProfile
import com.example.model.normalizePhoneNumber
import com.example.model.sanitizeDialableNumber
import com.example.pipeline.LiveCallPipeline
import com.example.pipeline.RawAudioChunk
import com.example.service.AmanServiceBridge
import com.example.service.CallProtectionService
import com.example.service.SimAccountOption
import com.example.service.TelecomCallBridge
import com.example.InCallActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.sqrt

private const val TAG = "AmanViewModel"

data class EnrollmentUiState(
    val contact: DeviceContact? = null,
    val isRecording: Boolean = false,
    val isProcessing: Boolean = false,
    val elapsedSec: Int = 0,
    val targetSec: Int = 60,
    val amplitudes: List<Float> = List(24) { 0.08f },
    val extractedProfile: VoiceprintProfile? = null,
    val savedSuccess: Boolean = false,
    val errorAr: String? = null,
    val errorEn: String? = null
)

data class MicTestUiState(
    val isRunning: Boolean = false,
    val peakDb: Float? = null,
    val resultStatus: MicTestStatus = MicTestStatus.UNKNOWN,
    val amplitudes: List<Float> = List(20) { 0.08f },
    val errorMessage: String? = null
)

data class DemoModeUiState(
    val realFileName: String? = null,
    val realDurationSec: Int = 0,
    val realVoiceprint: VoiceprintProfile? = null,
    val suspectFileName: String? = null,
    val suspectDurationSec: Int = 0,
    val suspectPcm: ShortArray? = null,
    val isLoadingReal: Boolean = false,
    val isLoadingSuspect: Boolean = false,
    val isRecordingReal: Boolean = false,
    val isRecordingSuspect: Boolean = false,
    val recordingSec: Int = 0,
    val isReplaying: Boolean = false,
    val fastReplay2x: Boolean = false,
    val errorAr: String? = null,
    val errorEn: String? = null
)

data class TestLabUiState(
    val targetDurationSec: Int = 15,
    val isRecording: Boolean = false,
    val recordingElapsedSec: Int = 0,
    val liveRmsDb: Float = -65f,
    val clippingDetected: Boolean = false,
    val amplitudes: List<Float> = List(24) { 0.06f },
    val isScoringClip: Boolean = false,
    val hasPendingClip: Boolean = false,
    val pendingDurationSec: Float = 0f,
    val pendingRmsDb: Float = -65f,
    val pendingClipped: Boolean = false,
    val pendingDetectorScore: Float? = null,
    val pendingIsRealHuman: Boolean = true,
    val pendingToolOrPhoneNote: String = "",
    val isExporting: Boolean = false,
    val lastExportPath: String? = null,
    val engineName: String = "",
    val isModelLoaded: Boolean = false,
    val modelDiagnostic: String = ""
)

class AmanViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val graph = AmanGraph.get(appContext)
    private val database = graph.database
    private val settingsRepo = graph.settingsRepo
    private val contactsRepo = graph.contactsRepo
    private val denoiser: AudioDenoiser = graph.denoiser
    private val verifier: SpeakerVerifier = graph.verifier
    private val antiSpoofDetector: AntiSpoofDetector = graph.antiSpoofDetector
    private val pipeline = graph.pipeline

    private val _isDefaultDialer = MutableStateFlow(checkIsDefaultDialer())
    val isDefaultDialer: StateFlow<Boolean> = _isDefaultDialer.asStateFlow()

    private val _simAccounts = MutableStateFlow(TelecomCallBridge.querySimAccounts(appContext))
    val simAccounts: StateFlow<List<SimAccountOption>> = _simAccounts.asStateFlow()

    private val _simSelectionMode = MutableStateFlow(SimSelectionMode.ASK_EVERY_TIME)
    val simSelectionMode: StateFlow<SimSelectionMode> = _simSelectionMode.asStateFlow()

    private val _pendingSimPickerCallNumber = MutableStateFlow<String?>(null)
    val pendingSimPickerCallNumber: StateFlow<String?> = _pendingSimPickerCallNumber.asStateFlow()

    private var lastDialedNumber: String = ""

    val settings: StateFlow<AmanSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AmanSettings())

    val contacts: StateFlow<List<DeviceContact>> = contactsRepo.mergedContacts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recents: StateFlow<List<CallSummaryRecord>> = kotlinx.coroutines.flow.combine(
        database.callRecordDao().observeAll(),
        contactsRepo.mergedContacts
    ) { list, contactList ->
        val byPhone = contactList.associateBy { it.normalizedPhone }
        list.map { entity ->
            val rec = entity.toDomain()
            val looksLikeNumber = rec.contactName.isBlank() || rec.contactName.none { it.isLetter() }
            if (!rec.isDemo && looksLikeNumber && rec.phoneNumber.isNotBlank()) {
                val match = byPhone[com.example.model.normalizePhoneNumber(rec.phoneNumber)]
                if (match != null && match.displayName.isNotBlank() && match.displayName.any { it.isLetter() }) {
                    rec.copy(contactName = match.displayName)
                } else {
                    rec
                }
            } else {
                rec
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val testLabClips: StateFlow<List<TestLabClip>> = database.testLabClipDao().observeAll()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val liveCallState: StateFlow<LiveCallUiState> = pipeline.state

    private val _dialpadNumber = MutableStateFlow("")
    val dialpadNumber: StateFlow<String> = _dialpadNumber.asStateFlow()

    val matchedDialpadContact: StateFlow<DeviceContact?> = combine(
        _dialpadNumber,
        contacts
    ) { number, list ->
        val norm = normalizePhoneNumber(number)
        if (norm.length < 4) null
        else list.firstOrNull { it.normalizedPhone == norm || it.normalizedPhone.endsWith(norm) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _enrollmentState = MutableStateFlow(EnrollmentUiState())
    val enrollmentState: StateFlow<EnrollmentUiState> = _enrollmentState.asStateFlow()

    private val _micTestState = MutableStateFlow(MicTestUiState())
    val micTestState: StateFlow<MicTestUiState> = _micTestState.asStateFlow()

    private val _demoState = MutableStateFlow(DemoModeUiState())
    val demoState: StateFlow<DemoModeUiState> = _demoState.asStateFlow()

    private val _testLabState = MutableStateFlow(
        TestLabUiState(
            engineName = antiSpoofDetector.engineName,
            isModelLoaded = antiSpoofDetector.isModelLoaded,
            modelDiagnostic = antiSpoofDetector.loadDiagnosticMessage
        )
    )
    val testLabState: StateFlow<TestLabUiState> = _testLabState.asStateFlow()

    private val _toastMessage = MutableStateFlow<Pair<String, String>?>(null)
    val toastMessage: StateFlow<Pair<String, String>?> = _toastMessage.asStateFlow()

    val denoiserEngineInfo: Pair<String, Boolean>
        get() = denoiser.engineName to denoiser.isNeuralModelLoaded

    val verifierEngineInfo: Pair<String, Boolean>
        get() = verifier.engineName to verifier.isNeuralModelLoaded

    val antiSpoofEngineInfo: Pair<String, Boolean>
        get() = antiSpoofDetector.engineName to antiSpoofDetector.isModelLoaded

    private var enrollmentJob: Job? = null
    @Volatile
    private var stopEnrollmentFlag = false
    private var demoReplayJob: Job? = null
    private var demoRecordJob: Job? = null
    @Volatile
    private var stopDemoRecordFlag = false
    private var testLabRecordJob: Job? = null
    @Volatile
    private var stopTestLabRecordFlag = false
    private var pendingTestLabPcm: ShortArray? = null

    init {
        AmanServiceBridge.activePipeline = pipeline
        viewModelScope.launch {
            settings.collect { pipeline.updateSettings(it) }
        }
        viewModelScope.launch {
            contactsRepo.refreshSystemContacts()
        }
        refreshSimAccounts()
    }

    fun checkIsDefaultDialer(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = appContext.getSystemService(RoleManager::class.java)
                rm?.isRoleHeld(RoleManager.ROLE_DIALER) == true
            } else {
                val tm = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                tm?.defaultDialerPackage == appContext.packageName
            }
        } catch (_: Exception) {
            false
        }
    }

    fun refreshDefaultDialerStatus() {
        _isDefaultDialer.value = checkIsDefaultDialer()
        refreshSimAccounts()
    }

    fun refreshSimAccounts() {
        _simAccounts.value = TelecomCallBridge.querySimAccounts(appContext)
    }

    fun setSimSelectionMode(mode: SimSelectionMode) {
        _simSelectionMode.value = mode
    }

    fun dismissSimPickerDialog() {
        _pendingSimPickerCallNumber.value = null
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun hasContactsPermission(): Boolean = contactsRepo.hasContactsPermission()

    fun hasCallPhonePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED

    fun refreshContacts() {
        viewModelScope.launch { contactsRepo.refreshSystemContacts() }
    }

    // --- Dialpad Actions ---
    fun appendDigit(digit: String) {
        if (_dialpadNumber.value.length < 22) {
            _dialpadNumber.update { it + digit }
        }
    }

    fun backspaceDigit() {
        _dialpadNumber.update { if (it.isNotEmpty()) it.dropLast(1) else "" }
    }

    fun clearDialpad() {
        _dialpadNumber.value = ""
    }

    fun setDialpadNumber(number: String) {
        _dialpadNumber.value = number
    }

    /**
     * Initiates an outgoing call respecting the user's Dual-SIM selection mode:
     * - If dialpad is empty, recalls the last dialed number into the dialpad (like native iOS/Android Phone).
     * - If mode is [SimSelectionMode.ASK_EVERY_TIME], opens the sleek Dual-SIM Picker sheet so the user
     *   can pick SIM 1 (الخط الأول) or SIM 2 (الخط الثاني).
     * - If mode is [SimSelectionMode.SIM_1] or [SimSelectionMode.SIM_2], places the call immediately on that line.
     */
    fun requestOutgoingCall(
        context: Context,
        rawNumber: String,
        onNeedActiveCallOverlay: () -> Unit = {}
    ) {
        val sanitized = sanitizeDialableNumber(rawNumber)
        if (sanitized.isBlank()) {
            val recall = lastDialedNumber.ifBlank {
                recents.value.firstOrNull { !it.isDemo && it.phoneNumber.isNotBlank() }?.phoneNumber.orEmpty()
            }
            if (recall.isNotBlank()) {
                _dialpadNumber.value = recall
            } else {
                _toastMessage.value =
                    "أدخل رقم الهاتف أولاً للاتصال" to "Enter a phone number first to place a call"
            }
            return
        }

        refreshSimAccounts()
        when (_simSelectionMode.value) {
            SimSelectionMode.SIM_1 -> {
                placeSystemCall(context, sanitized, chosenSimSlot = 1, startProtection = true)
                if (!checkIsDefaultDialer() && hasMicPermission()) {
                    onNeedActiveCallOverlay()
                }
            }
            SimSelectionMode.SIM_2 -> {
                placeSystemCall(context, sanitized, chosenSimSlot = 2, startProtection = true)
                if (!checkIsDefaultDialer() && hasMicPermission()) {
                    onNeedActiveCallOverlay()
                }
            }
            SimSelectionMode.ASK_EVERY_TIME -> {
                _pendingSimPickerCallNumber.value = sanitized
            }
        }
    }

    fun confirmSimAndPlaceCall(
        context: Context,
        simOption: SimAccountOption,
        rememberChoice: Boolean = false,
        onNeedActiveCallOverlay: () -> Unit = {}
    ) {
        val number = _pendingSimPickerCallNumber.value ?: _dialpadNumber.value
        _pendingSimPickerCallNumber.value = null
        if (rememberChoice) {
            _simSelectionMode.value = if (simOption.slotNumber == 2) SimSelectionMode.SIM_2 else SimSelectionMode.SIM_1
        }
        placeSystemCall(
            context = context,
            rawNumber = number,
            chosenSimSlot = simOption.slotNumber,
            startProtection = true
        )
        if (!checkIsDefaultDialer() && hasMicPermission()) {
            onNeedActiveCallOverlay()
        }
    }

    @SuppressLint("MissingPermission")
    fun placeSystemCall(
        context: Context,
        rawNumber: String,
        chosenSimSlot: Int? = null,
        startProtection: Boolean = true
    ) {
        val cleaned = sanitizeDialableNumber(rawNumber)
        if (cleaned.isBlank()) {
            _toastMessage.value =
                "الرقم غير صالح للاتصال" to "Invalid phone number"
            return
        }
        lastDialedNumber = cleaned
        val uri = Uri.fromParts("tel", cleaned, null)

        refreshSimAccounts()
        val accounts = _simAccounts.value
        val effectiveSlot = chosenSimSlot ?: when (_simSelectionMode.value) {
            SimSelectionMode.SIM_1 -> 1
            SimSelectionMode.SIM_2 -> 2
            SimSelectionMode.ASK_EVERY_TIME -> 1
        }
        val selectedSim = accounts.firstOrNull { it.slotNumber == effectiveSlot }
            ?: accounts.firstOrNull()
        val simLabel = selectedSim?.label ?: "SIM $effectiveSlot"

        // Resolve matching contact for instant preview
        val norm = normalizePhoneNumber(cleaned)
        val matchedContact = contacts.value.firstOrNull {
            norm.length >= 4 && (it.normalizedPhone == norm || it.normalizedPhone.endsWith(norm))
        }

        // Record user's chosen SIM in TelecomCallBridge so AmanInCallService honors it immediately
        TelecomCallBridge.setPreferredSimForNextCall(
            handle = selectedSim?.handle,
            slotNumber = effectiveSlot,
            label = simLabel
        )

        val isDefault = checkIsDefaultDialer()
        val hasCallPerm = hasCallPhonePermission()

        val placedViaTelecom = if (isDefault && hasCallPerm) {
            try {
                val tm = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                if (tm != null) {
                    // Prepare outgoing call preview so InCallActivity renders immediately with 0 lag
                    TelecomCallBridge.prepareOutgoingCallPreview(
                        phoneNumber = cleaned,
                        displayName = matchedContact?.displayName ?: cleaned,
                        simLabel = simLabel,
                        simSlot = effectiveSlot,
                        isProtected = matchedContact?.isProtected ?: false,
                        hasVoiceprint = matchedContact?.hasVoiceprint ?: false,
                        enrolledSampleSec = matchedContact?.sampleDurationSec ?: 0
                    )

                    val extras = Bundle()
                    try {
                        val targetHandle = selectedSim?.handle
                            ?: tm.callCapablePhoneAccounts.getOrNull(effectiveSlot - 1)
                            ?: tm.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL)
                            ?: tm.callCapablePhoneAccounts.firstOrNull()
                        if (targetHandle != null) {
                            extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, targetHandle)
                        }
                    } catch (_: Exception) {
                        // AmanInCallService.handleSelectPhoneAccount will select the preferred SIM
                    }

                    try {
                        tm.placeCall(uri, extras)
                    } catch (firstErr: Exception) {
                        Log.w(TAG, "placeCall with handle extra failed; retrying without extras", firstErr)
                        tm.placeCall(uri, Bundle())
                    }

                    // Launch InCallActivity immediately from foreground context
                    try {
                        val inCallIntent = Intent(context, InCallActivity::class.java).apply {
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                            )
                        }
                        context.startActivity(inCallIntent)
                    } catch (e: Exception) {
                        Log.w(TAG, "Foreground launch of InCallActivity deferred to InCallService", e)
                    }
                    true
                } else false
            } catch (e: Exception) {
                Log.w(TAG, "TelecomManager.placeCall failed; falling back to Intent", e)
                false
            }
        } else false

        if (!placedViaTelecom) {
            val slotZeroBased = (effectiveSlot - 1).coerceAtLeast(0)
            val action = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
            val intent = Intent(action, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // Pass standard multi-SIM slot extras for Samsung/Xiaomi/Oppo/Realme/AOSP dialers
                selectedSim?.handle?.let { handle ->
                    putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
                }
                putExtra("com.android.phone.extra.slot", slotZeroBased)
                putExtra("simSlot", slotZeroBased)
                putExtra("com.android.phone.force.slot", true)
                putExtra("Subscription", slotZeroBased)
            }
            try {
                context.startActivity(intent)
                if (startProtection && hasMicPermission() && action == Intent.ACTION_CALL) {
                    startLiveCallProtection(cleaned, matchedContact)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unable to launch telephony intent", e)
                _toastMessage.value =
                    "تعذر إجراء المكالمة — تأكد من وجود شريحة SIM وتفعيل أذونات الاتصال" to
                        "Unable to place call — check SIM status and phone permissions"
            }
        }
    }

    // --- Contacts & Protection ---
    fun toggleProtectContact(contact: DeviceContact) {
        viewModelScope.launch { contactsRepo.toggleProtection(contact) }
    }

    fun addManualContact(name: String, phone: String) {
        if (name.isBlank() || phone.isBlank()) return
        viewModelScope.launch {
            contactsRepo.addManualProtectedContact(name, phone)
            _toastMessage.value =
                "تمت إضافة $name إلى جهات الاتصال المحمية" to "Added $name to protected contacts"
        }
    }

    fun deleteContactVoiceprint(contact: DeviceContact) {
        viewModelScope.launch {
            contactsRepo.deleteVoiceprint(contact.contactKey)
            _toastMessage.value =
                "تم حذف البصمة الصوتية لـ ${contact.displayName}" to "Deleted voiceprint for ${contact.displayName}"
        }
    }

    // --- Voice Enrollment (~60s) ---
    fun beginEnrollmentFor(contact: DeviceContact) {
        cancelEnrollmentRecording()
        _enrollmentState.value = EnrollmentUiState(contact = contact)
    }

    fun startEnrollmentRecording() {
        val contact = _enrollmentState.value.contact ?: return
        if (!hasMicPermission()) {
            _enrollmentState.update {
                it.copy(
                    errorAr = "يرجى منح إذن الميكروفون لتسجيل البصمة الصوتية",
                    errorEn = "Please grant microphone permission to enroll voice"
                )
            }
            return
        }
        stopEnrollmentFlag = false
        enrollmentJob?.cancel()
        _enrollmentState.update {
            it.copy(
                isRecording = true,
                isProcessing = false,
                elapsedSec = 0,
                extractedProfile = null,
                savedSuccess = false,
                errorAr = null,
                errorEn = null
            )
        }

        enrollmentJob = viewModelScope.launch {
            try {
                val pcm = MicCaptureController.recordSample(
                    maxDurationSec = 60,
                    onAmplitude = { amp ->
                        _enrollmentState.update { s ->
                            s.copy(amplitudes = s.amplitudes.drop(1) + amp)
                        }
                    },
                    onProgressSec = { sec ->
                        _enrollmentState.update { it.copy(elapsedSec = sec) }
                    },
                    shouldStop = { stopEnrollmentFlag }
                )

                val durationSec = (pcm.size / MicCaptureController.SAMPLE_RATE).coerceAtLeast(1)
                if (durationSec < 10) {
                    _enrollmentState.update {
                        it.copy(
                            isRecording = false,
                            errorAr = "التسجيل قصير جداً — يرجى قراءة الجمل لمدة 15 إلى 60 ثانية على الأقل",
                            errorEn = "Recording too short — please read aloud for at least 15–60 seconds"
                        )
                    }
                    return@launch
                }

                _enrollmentState.update { it.copy(isRecording = false, isProcessing = true) }

                val profile = withContext(Dispatchers.Default) {
                    val denoised = denoiser.denoise(pcm, MicCaptureController.SAMPLE_RATE)
                    verifier.extractVoiceprint(denoised, MicCaptureController.SAMPLE_RATE)
                }

                if (profile.voicedDurationSec < 2.5f || profile.rmsDb < -54f) {
                    _enrollmentState.update {
                        it.copy(
                            isProcessing = false,
                            errorAr = "لم نتمكن من التقاط صوت واضح — اقترب من الميكروفون وحاول مجدداً",
                            errorEn = "Voice was too quiet or silent — move closer to the mic and retry"
                        )
                    }
                    return@launch
                }

                contactsRepo.saveVoiceprint(contact, profile, durationSec)
                _enrollmentState.update {
                    it.copy(
                        isProcessing = false,
                        extractedProfile = profile,
                        savedSuccess = true
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice enrollment failed", e)
                _enrollmentState.update {
                    it.copy(
                        isRecording = false,
                        isProcessing = false,
                        errorAr = "تعذر تسجيل الصوت: تحقق من إذن الميكروفون",
                        errorEn = "Recording failed: check microphone availability"
                    )
                }
            }
        }
    }

    fun finishEnrollmentEarly() {
        stopEnrollmentFlag = true
    }

    fun cancelEnrollmentRecording() {
        stopEnrollmentFlag = true
        enrollmentJob?.cancel()
        enrollmentJob = null
        _enrollmentState.update { it.copy(isRecording = false, isProcessing = false) }
    }

    // --- Live Call Protection ---
    fun startLiveCallProtection(phoneNumber: String, explicitContact: DeviceContact? = null) {
        if (!hasMicPermission()) {
            _toastMessage.value =
                "إذن الميكروفون مطلوب للاستماع للمكالمة" to "Microphone permission is required to monitor calls"
            return
        }
        viewModelScope.launch {
            val matched = explicitContact ?: contactsRepo.findByPhoneNumber(phoneNumber)
            val name = matched?.displayName ?: phoneNumber.ifBlank { "مكالمة نشطة" }
            val num = matched?.phoneNumber ?: phoneNumber
            // Analysis listens through the handset microphone, so the remote
            // caller must be routed through speakerphone first.
            TelecomCallBridge.forceAnalysisAudio()
            pipeline.startSession(
                contactName = name,
                phoneNumber = num,
                voiceprint = matched?.voiceprint,
                isDemo = false,
                settings = settings.value
            )
            CallProtectionService.start(appContext, name)
        }
    }

    fun stopLiveCallProtection() {
        demoReplayJob?.cancel()
        demoReplayJob = null
        _demoState.update { it.copy(isReplaying = false) }
        CallProtectionService.stop(appContext)
        viewModelScope.launch {
            pipeline.stopSessionAndSave()
        }
    }

    fun toggleSpeakerphone() {
        try {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            @Suppress("DEPRECATION")
            val next = !am.isSpeakerphoneOn
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = next
            pipeline.updateSpeakerState(next)
        } catch (e: Exception) {
            Log.w(TAG, "Speakerphone toggle failed", e)
        }
    }

    // --- Mic Test During Call ---
    fun runMicTest() {
        if (!hasMicPermission()) {
            _micTestState.update {
                it.copy(errorMessage = "Microphone permission is required.")
            }
            return
        }
        viewModelScope.launch {
            _micTestState.value = MicTestUiState(isRunning = true)
            val (peakDb, statusStr) = MicCaptureController.runMicCaptureProbe(
                durationSec = 4,
                onAmplitude = { amp ->
                    _micTestState.update { s ->
                        s.copy(amplitudes = s.amplitudes.drop(1) + amp)
                    }
                }
            )
            val status = when (statusStr) {
                "SUPPORTED" -> MicTestStatus.SUPPORTED
                "SILENCED" -> MicTestStatus.SILENCED
                else -> MicTestStatus.SILENCED
            }
            settingsRepo.setMicTestStatus(status)
            _micTestState.update {
                it.copy(
                    isRunning = false,
                    peakDb = peakDb,
                    resultStatus = status
                )
            }
        }
    }

    // --- Demo Mode (Real vs Suspect Audio Files or Live Mic Samples) ---
    fun loadDemoRealAudio(uri: Uri) {
        viewModelScope.launch {
            _demoState.update { it.copy(isLoadingReal = true, errorAr = null, errorEn = null) }
            try {
                val fileName = resolveDisplayName(uri) ?: "real_voice.audio"
                val pcm = AudioFileDecoder.decodeUriToMono16k(appContext, uri)
                val profile = withContext(Dispatchers.Default) {
                    val denoised = denoiser.denoise(pcm, MicCaptureController.SAMPLE_RATE)
                    verifier.extractVoiceprint(denoised, MicCaptureController.SAMPLE_RATE)
                }
                _demoState.update {
                    it.copy(
                        isLoadingReal = false,
                        realFileName = fileName,
                        realDurationSec = (pcm.size / MicCaptureController.SAMPLE_RATE).coerceAtLeast(1),
                        realVoiceprint = profile
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed decoding real demo audio", e)
                _demoState.update {
                    it.copy(
                        isLoadingReal = false,
                        errorAr = "تعذر قراءة ملف الصوت الحقيقي — جرّب ملف WAV أو MP3 أو M4A",
                        errorEn = "Could not decode real voice audio file — try WAV, MP3, or M4A"
                    )
                }
            }
        }
    }

    fun loadDemoSuspectAudio(uri: Uri) {
        viewModelScope.launch {
            _demoState.update { it.copy(isLoadingSuspect = true, errorAr = null, errorEn = null) }
            try {
                val fileName = resolveDisplayName(uri) ?: "suspect_call.audio"
                val pcm = AudioFileDecoder.decodeUriToMono16k(appContext, uri)
                _demoState.update {
                    it.copy(
                        isLoadingSuspect = false,
                        suspectFileName = fileName,
                        suspectDurationSec = (pcm.size / MicCaptureController.SAMPLE_RATE).coerceAtLeast(1),
                        suspectPcm = pcm
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed decoding suspect demo audio", e)
                _demoState.update {
                    it.copy(
                        isLoadingSuspect = false,
                        errorAr = "تعذر قراءة ملف المكالمة المشتبه بها — جرّب ملف WAV أو MP3 أو M4A",
                        errorEn = "Could not decode suspect audio file — try WAV, MP3, or M4A"
                    )
                }
            }
        }
    }

    fun recordDemoSample(isRealSlot: Boolean) {
        if (!hasMicPermission()) {
            _demoState.update {
                it.copy(
                    errorAr = "يرجى منح إذن الميكروفون للتسجيل",
                    errorEn = "Please grant microphone permission to record"
                )
            }
            return
        }
        stopDemoRecordFlag = false
        demoRecordJob?.cancel()
        _demoState.update {
            it.copy(
                isRecordingReal = isRealSlot,
                isRecordingSuspect = !isRealSlot,
                recordingSec = 0,
                errorAr = null,
                errorEn = null
            )
        }
        demoRecordJob = viewModelScope.launch {
            try {
                val maxSec = if (isRealSlot) 20 else 35
                val pcm = MicCaptureController.recordSample(
                    maxDurationSec = maxSec,
                    onAmplitude = {},
                    onProgressSec = { sec -> _demoState.update { it.copy(recordingSec = sec) } },
                    shouldStop = { stopDemoRecordFlag }
                )
                val dur = (pcm.size / MicCaptureController.SAMPLE_RATE).coerceAtLeast(1)
                if (isRealSlot) {
                    val profile = withContext(Dispatchers.Default) {
                        val denoised = denoiser.denoise(pcm, MicCaptureController.SAMPLE_RATE)
                        verifier.extractVoiceprint(denoised, MicCaptureController.SAMPLE_RATE)
                    }
                    _demoState.update {
                        it.copy(
                            isRecordingReal = false,
                            realFileName = "تسجيل صوت حقيقي (${dur}s)",
                            realDurationSec = dur,
                            realVoiceprint = profile
                        )
                    }
                } else {
                    _demoState.update {
                        it.copy(
                            isRecordingSuspect = false,
                            suspectFileName = "تسجيل مكالمة تجريبية (${dur}s)",
                            suspectDurationSec = dur,
                            suspectPcm = pcm
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _demoState.update {
                    it.copy(
                        isRecordingReal = false,
                        isRecordingSuspect = false,
                        errorAr = "تعذر تسجيل العينة الصوتية",
                        errorEn = "Failed to record audio sample"
                    )
                }
            }
        }
    }

    fun stopDemoRecording() {
        stopDemoRecordFlag = true
    }

    fun setDemoFastReplay(fast: Boolean) {
        _demoState.update { it.copy(fastReplay2x = fast) }
    }

    fun startDemoReplay(onSessionStarted: () -> Unit) {
        val current = _demoState.value
        val suspectPcm = current.suspectPcm
        if (suspectPcm == null || suspectPcm.isEmpty()) {
            _demoState.update {
                it.copy(
                    errorAr = "اختر أو سجّل ملف الصوت المشتبه به أولاً",
                    errorEn = "Select or record a suspect audio file first"
                )
            }
            return
        }

        demoReplayJob?.cancel()
        val contactLabel = current.realFileName?.substringBeforeLast('.') ?: "اختبار تجريبي"
        pipeline.startSession(
            contactName = contactLabel,
            phoneNumber = "DEMO",
            voiceprint = current.realVoiceprint,
            isDemo = true,
            settings = settings.value
        )
        pipeline.updateAudioSourceLabel("DEMO_FILE_PIPELINE")
        _demoState.update { it.copy(isReplaying = true, errorAr = null, errorEn = null) }
        onSessionStarted()

        demoReplayJob = viewModelScope.launch(Dispatchers.IO) {
            val chunkSize = MicCaptureController.SAMPLE_RATE * 5 // exact 5-second chunks
            val totalChunks = ((suspectPcm.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
            val stepDelayMs = if (current.fastReplay2x) 250L else 500L
            val audioTrack = createDemoAudioTrack()
            try {
                audioTrack?.play()
                var chunkIndex = 0
                var pos = 0
                while (isActive && pos < suspectPcm.size) {
                    val end = minOf(pos + chunkSize, suspectPcm.size)
                    val slice = ShortArray(chunkSize)
                    System.arraycopy(suspectPcm, pos, slice, 0, end - pos)
                    chunkIndex++

                    // Stream waveform bars smoothly over the 5s chunk (10 steps of 0.5s)
                    val subStepSamples = chunkSize / 10
                    for (sub in 0 until 10) {
                        if (!isActive) break
                        val subStart = sub * subStepSamples
                        val subEnd = minOf(subStart + subStepSamples, slice.size)
                        if (!current.fastReplay2x && audioTrack != null) {
                            try {
                                audioTrack.write(slice, subStart, subEnd - subStart)
                            } catch (_: Exception) {
                            }
                        } else {
                            delay(stepDelayMs)
                        }
                        var sq = 0.0
                        for (i in subStart until subEnd) {
                            val n = slice[i] / 32768.0
                            sq += n * n
                        }
                        val rms = sqrt(sq / (subEnd - subStart).coerceAtLeast(1)).toFloat()
                        pipeline.pushLiveAmplitude((rms * 4.5f).coerceIn(0.06f, 1f))
                    }

                    pipeline.submitChunk(
                        RawAudioChunk(
                            chunkIndex = chunkIndex,
                            timestampSec = chunkIndex * 5,
                            pcm16 = slice,
                            sampleRate = MicCaptureController.SAMPLE_RATE
                        )
                    )
                    pos = end
                }
                // Wait briefly for last queued chunk to settle
                delay(3500L)
            } finally {
                try { audioTrack?.stop() } catch (_: Exception) {}
                try { audioTrack?.release() } catch (_: Exception) {}
                _demoState.update { it.copy(isReplaying = false) }
            }
        }
    }

    private fun createDemoAudioTrack(): AudioTrack? {
        return try {
            val minBuf = AudioTrack.getMinBufferSize(
                MicCaptureController.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(MicCaptureController.SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }

    // --- Test Lab & Empirical Threshold Calibration ---
    fun setTestLabDurationSec(durationSec: Int) {
        _testLabState.update { it.copy(targetDurationSec = durationSec.coerceIn(10, 20)) }
    }

    fun startTestLabRecording() {
        if (!hasMicPermission()) {
            _toastMessage.value =
                "يرجى منح إذن الميكروفون للتسجيل في المختبر" to "Please grant microphone permission to record in Test Lab"
            return
        }
        stopTestLabRecordFlag = false
        testLabRecordJob?.cancel()
        pendingTestLabPcm = null

        _testLabState.update {
            it.copy(
                isRecording = true,
                recordingElapsedSec = 0,
                liveRmsDb = -65f,
                clippingDetected = false,
                hasPendingClip = false,
                pendingDetectorScore = null,
                isScoringClip = false,
                engineName = antiSpoofDetector.engineName,
                isModelLoaded = antiSpoofDetector.isModelLoaded,
                modelDiagnostic = antiSpoofDetector.loadDiagnosticMessage
            )
        }

        val targetSec = _testLabState.value.targetDurationSec
        testLabRecordJob = viewModelScope.launch {
            try {
                var observedClipping = false
                val pcm = MicCaptureController.recordRawClipWithMeter(
                    maxDurationSec = targetSec,
                    onMeterUpdate = { amp, rmsDb, isClip ->
                        if (isClip) observedClipping = true
                        _testLabState.update { s ->
                            s.copy(
                                liveRmsDb = rmsDb,
                                clippingDetected = s.clippingDetected || isClip,
                                amplitudes = s.amplitudes.drop(1) + amp
                            )
                        }
                    },
                    onProgressSec = { sec ->
                        _testLabState.update { it.copy(recordingElapsedSec = sec) }
                    },
                    shouldStop = { stopTestLabRecordFlag }
                )

                if (pcm.size < AntiSpoofConfig.MIN_USABLE_SAMPLES) {
                    _testLabState.update { it.copy(isRecording = false) }
                    _toastMessage.value =
                        "التسجيل قصير جداً — يرجى التسجيل لمدة 3 ثوانٍ على الأقل" to "Clip too short — record at least 3 seconds"
                    return@launch
                }

                val gate = AntiSpoofConfig.evaluateQualityGate(pcm)
                val durSec = (pcm.size.toFloat() / MicCaptureController.SAMPLE_RATE.toFloat()).coerceAtLeast(1f)
                val clipped = observedClipping || gate.clippingRatio > AntiSpoofConfig.MAX_CLIPPING_RATIO

                pendingTestLabPcm = pcm
                _testLabState.update {
                    it.copy(
                        isRecording = false,
                        isScoringClip = true,
                        hasPendingClip = true,
                        pendingDurationSec = durSec,
                        pendingRmsDb = gate.rmsDb,
                        pendingClipped = clipped
                    )
                }

                val score = antiSpoofDetector.scoreFullClip(pcm)
                _testLabState.update {
                    it.copy(
                        isScoringClip = false,
                        pendingDetectorScore = score,
                        engineName = antiSpoofDetector.engineName,
                        isModelLoaded = antiSpoofDetector.isModelLoaded,
                        modelDiagnostic = antiSpoofDetector.loadDiagnosticMessage
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Test Lab raw recording failed", e)
                _testLabState.update { it.copy(isRecording = false, isScoringClip = false) }
                _toastMessage.value =
                    "تعذر تسجيل المقطع في المختبر" to "Failed to record clip in Test Lab"
            }
        }
    }

    fun stopTestLabRecording() {
        stopTestLabRecordFlag = true
    }

    fun selectPendingTestLabClass(isRealHuman: Boolean) {
        _testLabState.update { it.copy(pendingIsRealHuman = isRealHuman) }
    }

    fun updatePendingTestLabToolNote(note: String) {
        _testLabState.update { it.copy(pendingToolOrPhoneNote = note) }
    }

    fun discardPendingTestLabClip() {
        pendingTestLabPcm = null
        _testLabState.update {
            it.copy(
                hasPendingClip = false,
                pendingDetectorScore = null,
                isScoringClip = false
            )
        }
    }

    fun savePendingTestLabClip() {
        val pcm = pendingTestLabPcm ?: return
        val current = _testLabState.value
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val now = System.currentTimeMillis()
                val wavFile = TestLabStorage.saveRecordedClipWav(
                    context = appContext,
                    pcm16 = pcm,
                    isRealHuman = current.pendingIsRealHuman,
                    timestampMs = now
                )
                val entity = TestLabClipEntity(
                    fileName = wavFile.name,
                    filePath = wavFile.absolutePath,
                    isRealHuman = current.pendingIsRealHuman,
                    toolOrPhoneNote = current.pendingToolOrPhoneNote.trim(),
                    durationSec = current.pendingDurationSec.toInt().coerceAtLeast(1),
                    detectorScore = current.pendingDetectorScore,
                    rmsDb = current.pendingRmsDb,
                    clipped = current.pendingClipped,
                    createdAt = now
                )
                database.testLabClipDao().insert(entity)
                pendingTestLabPcm = null
                _testLabState.update {
                    it.copy(
                        hasPendingClip = false,
                        pendingDetectorScore = null
                    )
                }
                _toastMessage.value =
                    "تم حفظ المقطع (${wavFile.name})" to "Saved clip (${wavFile.name})"
            } catch (e: Exception) {
                Log.e(TAG, "Failed saving Test Lab clip", e)
                _toastMessage.value =
                    "تعذر حفظ ملف WAV للمقطع" to "Failed to save WAV clip"
            }
        }
    }

    fun deleteTestLabClip(clip: TestLabClip) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                File(TestLabStorage.clipsDir(appContext), clip.fileName).delete()
            } catch (_: Exception) {
            }
            database.testLabClipDao().deleteById(clip.id)
        }
    }

    fun exportTestLabDataset() {
        val clips = testLabClips.value
        if (clips.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            _testLabState.update { it.copy(isExporting = true) }
            try {
                val outcome = TestLabStorage.exportDataset(appContext, clips)
                _testLabState.update {
                    it.copy(
                        isExporting = false,
                        lastExportPath = "${outcome.exportRootDirPath}\nCSV: ${outcome.csvFilePath}\nZIP: ${outcome.zipFilePath}"
                    )
                }
                _toastMessage.value =
                    "تم تصدير ${outcome.realExportedCount} مقطع بشري و ${outcome.fakeExportedCount} مقطع AI + CSV" to
                        "Exported ${outcome.realExportedCount} real & ${outcome.fakeExportedCount} fake WAVs + CSV"
            } catch (e: Exception) {
                Log.e(TAG, "Failed exporting Test Lab dataset", e)
                _testLabState.update { it.copy(isExporting = false) }
                _toastMessage.value =
                    "فشل تصدير ملفات WAV و CSV" to "Failed to export WAV and CSV files"
            }
        }
    }

    fun importAntiSpoofOnnxModel(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = antiSpoofDetector.importExternalModel(uri)
            _testLabState.update {
                it.copy(
                    engineName = antiSpoofDetector.engineName,
                    isModelLoaded = antiSpoofDetector.isModelLoaded,
                    modelDiagnostic = antiSpoofDetector.loadDiagnosticMessage
                )
            }
            pipeline.updateSettings(settings.value)
            if (loaded) {
                // Re-score pending clip if present
                val pending = pendingTestLabPcm
                if (pending != null) {
                    val s = antiSpoofDetector.scoreFullClip(pending)
                    _testLabState.update { it.copy(pendingDetectorScore = s) }
                }
                _toastMessage.value =
                    "تم تحميل نموذج antispoof.onnx بنجاح" to "Loaded antispoof.onnx model"
            } else {
                _toastMessage.value =
                    "تعذر تحميل ملف ONNX — تأكد من أنه ملف antispoof.onnx صالح" to
                        "Failed to load ONNX file — verify it is a valid antispoof.onnx"
            }
        }
    }

    fun rescoreAllTestLabClips() {
        if (!antiSpoofDetector.isModelLoaded) return
        val clips = testLabClips.value
        viewModelScope.launch(Dispatchers.IO) {
            var updated = 0
            val dir = TestLabStorage.clipsDir(appContext)
            for (clip in clips) {
                val wavFile = File(dir, clip.fileName)
                val pcm = TestLabStorage.readWav16kMono(wavFile) ?: continue
                val score = antiSpoofDetector.scoreFullClip(pcm)
                if (score != null) {
                    database.testLabClipDao().updateScore(clip.id, score)
                    updated++
                }
            }
            _toastMessage.value =
                "تم تحديث مؤشر الكاشف لـ $updated مقطع" to "Re-scored $updated saved clips"
        }
    }

    fun saveCalibratedThreshold(threshold: Float) {
        viewModelScope.launch {
            settingsRepo.setAntiSpoofThreshold(threshold)
            _toastMessage.value =
                "تم اعتماد الحد الفاصل (${String.format(Locale.US, "%.2f", threshold)})" to
                    "Saved calibrated threshold (${String.format(Locale.US, "%.2f", threshold)})"
        }
    }

    fun clearCalibratedThreshold() {
        viewModelScope.launch {
            settingsRepo.setAntiSpoofThreshold(null)
            _toastMessage.value =
                "تم إلغاء معايرة الكاشف (غير مُعاير)" to "Cleared detector threshold (not calibrated)"
        }
    }

    // --- Settings Actions ---
    fun setLanguage(lang: AppLanguage) = viewModelScope.launch { settingsRepo.setLanguage(lang) }
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { settingsRepo.setThemeMode(mode) }
    fun setFamilySafeWord(word: String) = viewModelScope.launch { settingsRepo.setFamilySafeWord(word) }
    fun setSensitivity(level: SensitivityLevel) = viewModelScope.launch { settingsRepo.setSensitivity(level) }
    fun setLiveNotesEnabled(enabled: Boolean) = viewModelScope.launch { settingsRepo.setLiveNotesEnabled(enabled) }
    fun setAiConsentGranted(granted: Boolean) = viewModelScope.launch { settingsRepo.setAiConsentGranted(granted) }
    fun dismissFirstRunBanner() = viewModelScope.launch { settingsRepo.dismissFirstRunBanner() }

    fun deleteCallRecord(id: Long) = viewModelScope.launch {
        database.callRecordDao().deleteById(id)
    }

    fun deleteAllVoiceData() = viewModelScope.launch {
        contactsRepo.deleteAllVoiceData(database.callRecordDao())
        database.testLabClipDao().deleteAll()
        try {
            TestLabStorage.clipsDir(appContext).listFiles()?.forEach { it.delete() }
        } catch (_: Exception) {
        }
        _toastMessage.value =
            "تم مسح جميع البصمات الصوتية وسجل المكالمات محلياً" to "Deleted all local voiceprints and call history"
    }

    override fun onCleared() {
        // Shared graph denoiser/verifier stay alive across MainActivity & InCallService
        super.onCleared()
    }
}
