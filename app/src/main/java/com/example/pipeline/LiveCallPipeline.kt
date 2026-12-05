package com.example.pipeline

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.example.ai.ModulateAnalysisOutcome
import com.example.ai.ModulateVoiceAnalyzer
import com.example.audio.FftMath
import com.example.data.CallRecordDao
import com.example.data.CallRecordEntity
import com.example.ml.AntiSpoofConfig
import com.example.ml.AntiSpoofDetector
import com.example.ml.AntiSpoofRollingTracker
import com.example.ml.AudioDenoiser
import com.example.ml.OnnxAntiSpoofDetector
import com.example.ml.SpeakerVerifier
import com.example.model.AmanSettings
import com.example.model.HighestRiskMoment
import com.example.model.LiveCallUiState
import com.example.model.LiveNote
import com.example.model.RiskLevel
import com.example.model.SensitivityLevel
import com.example.model.VoiceprintProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val TAG = "LiveCallPipeline"

data class RawAudioChunk(
    val chunkIndex: Int,
    val timestampSec: Int,
    val pcm16: ShortArray,
    val sampleRate: Int = 16000
)

/**
 * Real-time live call voice-clone & scam analysis pipeline:
 * - Processes consecutive 5-second audio chunks without ever blocking the UI.
 * - Combines:
 *   1) On-device denoiser + telephony-band speaker voiceprint matching (rolling window)
 *   2) On-device AASIST-L anti-spoofing ONNX detector on RAW chunk audio (when calibrated)
 *   3) On-device acoustic deepfake forensics (F0 jitter, shimmer, pitch flatness, spectral flatness)
 *   4) Modulate streaming synthetic-voice detection + local voice identity matching
 *   5) Deterministic Arabic (Egyptian/Gulf/MSA) + English high-risk scam phrase safety net
 * - Keeps 0-20s calm warmup (with immediate override only on unmistakable high-confidence scam/clone danger).
 * - Persists final verdict, highest risk moment, and timeline notes into Room.
 */
class LiveCallPipeline(
    private val context: Context,
    private val denoiser: AudioDenoiser,
    private val verifier: SpeakerVerifier,
    private val antiSpoofDetector: AntiSpoofDetector = OnnxAntiSpoofDetector(context),
    private val modulateAnalyzer: ModulateVoiceAnalyzer,
    private val callRecordDao: CallRecordDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(
        LiveCallUiState(
            activeDenoiserEngine = denoiser.engineName,
            activeVerifierEngine = verifier.engineName,
            activeAntiSpoofEngine = antiSpoofDetector.engineName,
            antiSpoofModelLoaded = antiSpoofDetector.isModelLoaded
        )
    )
    val state: StateFlow<LiveCallUiState> = _state.asStateFlow()

    private var chunkChannel: Channel<RawAudioChunk>? = null
    private var workerJob: Job? = null
    private var timerJob: Job? = null

    private var enrolledVoiceprint: VoiceprintProfile? = null
    private var currentSettings: AmanSettings = AmanSettings()
    private var sessionStartTimeMs: Long = 0L

    // Rolling windows (last 6 chunks = 30 seconds)
    private val rollingSimilarity = ArrayDeque<Float>()
    private val rollingSynthetic = ArrayDeque<Float>()
    private val rollingScam = ArrayDeque<Float>()
    private val antiSpoofRolling = AntiSpoofRollingTracker(AntiSpoofConfig.ROLLING_WINDOW_CHUNKS)
    private var rollingSummary: String = ""
    private var silentStreakCount: Int = 0
    private var isFarEndCapture: Boolean = false
    private var captureNoticeAr: String? = null
    private var captureNoticeEn: String? = null
    private var previousRevealedVerdict: RiskLevel = RiskLevel.LISTENING
    private var previousSimilarityAvg: Int? = null
    private var highestRiskMoment: HighestRiskMoment? = null
    private var noteCounter = 0

    // High-signal Arabic (Egyptian + MSA + Gulf) & English scam phrases as deterministic safety net
    private val highRiskScamPatterns = listOf(
        "فودافون كاش" to "ذكر تحويل عبر فودافون كاش",
        "انستاباي" to "ذكر تحويل عبر إنستاباي",
        "إنستاباي" to "ذكر تحويل عبر إنستاباي",
        "كود التفعيل" to "طلب رمز أو كود تفعيل",
        "الكود اللي وصلك" to "طلب الكود المرسل في رسالة",
        "الرقم السري" to "طلب الرقم السري",
        "متقولش لحد" to "طلب إخفاء المكالمة عن الآخرين",
        "ما تقولش لحد" to "طلب إخفاء المكالمة عن الآخرين",
        "لا تخبر أحدا" to "طلب إخفاء المكالمة عن الآخرين",
        "لا تخبر أحد" to "طلب إخفاء المكالمة عن الآخرين",
        "رقمي الجديد" to "ادّعاء الاتصال من رقم جديد",
        "رقم جديد" to "ادّعاء الاتصال من رقم جديد",
        "حولي فلوس" to "طلب تحويل أموال عاجل",
        "حول فلوس" to "طلب تحويل أموال عاجل",
        "تحويل فوري" to "طلب تحويل أموال فوري",
        "البنك المركزي" to "انتحال صفة جهة مصرفية",
        "تحديث بيانات" to "طلب تحديث بيانات بنكية",
        "أرقام الكارت" to "طلب بيانات البطاقة البنكية",
        "cvv" to "طلب رمز الأمان للبطاقة",
        "otp" to "طلب رمز التحقق OTP",
        "don't tell anyone" to "طلب إخفاء المكالمة عن الآخرين",
        "gift card" to "طلب بطاقات هدايا",
        "wire transfer" to "طلب تحويل بنكي عاجل"
    )

    fun updateSettings(settings: AmanSettings) {
        currentSettings = settings
        AntiSpoofConfig.calibratedThreshold = settings.antiSpoofThreshold
        _state.update {
            it.copy(
                antiSpoofThreshold = settings.antiSpoofThreshold,
                activeAntiSpoofEngine = antiSpoofDetector.engineName,
                antiSpoofModelLoaded = antiSpoofDetector.isModelLoaded
            )
        }
    }

    fun updateSpeakerState(isSpeakerOn: Boolean) {
        _state.update { it.copy(isSpeakerOn = isSpeakerOn) }
    }

    fun updateAudioSourceLabel(label: String) {
        isFarEndCapture = label.startsWith("FAR_END")
        _state.update { it.copy(audioSourceLabel = label) }
    }

    /**
     * Surfaces a capture problem in the live call UI. The far-end path must never fail
     * quietly and leave the user thinking the call is being analyzed.
     */
    fun reportCaptureProblem(reasonAr: String, reasonEn: String) {
        captureNoticeAr = reasonAr
        captureNoticeEn = reasonEn
        _state.update { it.copy(warningBannerAr = reasonAr, warningBannerEn = reasonEn) }
    }

    fun clearCaptureProblem() {
        captureNoticeAr = null
        captureNoticeEn = null
    }

    fun pushLiveAmplitude(normalizedAmp: Float) {
        _state.update { s ->
            if (!s.isActive) return@update s
            val next = s.liveAmplitudes.drop(1) + normalizedAmp.coerceIn(0.05f, 1f)
            s.copy(liveAmplitudes = next)
        }
    }

    fun startSession(
        contactName: String,
        phoneNumber: String,
        voiceprint: VoiceprintProfile?,
        isDemo: Boolean,
        settings: AmanSettings
    ) {
        stopJobsOnly()
        currentSettings = settings
        AntiSpoofConfig.calibratedThreshold = settings.antiSpoofThreshold
        enrolledVoiceprint = voiceprint
        sessionStartTimeMs = System.currentTimeMillis()
        rollingSimilarity.clear()
        rollingSynthetic.clear()
        rollingScam.clear()
        antiSpoofRolling.clear()
        rollingSummary = ""
        silentStreakCount = 0
        isFarEndCapture = false
        captureNoticeAr = null
        captureNoticeEn = null
        previousRevealedVerdict = RiskLevel.LISTENING
        previousSimilarityAvg = null
        highestRiskMoment = null
        noteCounter = 0

        _state.value = LiveCallUiState(
            isActive = true,
            isDemo = isDemo,
            contactName = contactName.ifBlank { phoneNumber.ifBlank { "مكالمة نشطة" } },
            phoneNumber = phoneNumber,
            hasEnrolledVoiceprint = voiceprint != null,
            elapsedSec = 0,
            warmupProgress = 0f,
            verdictRevealed = false,
            aiAnalyzing = true,
            riskLevel = RiskLevel.LISTENING,
            activeDenoiserEngine = denoiser.engineName,
            activeVerifierEngine = verifier.engineName,
            activeAntiSpoofEngine = antiSpoofDetector.engineName,
            antiSpoofModelLoaded = antiSpoofDetector.isModelLoaded,
            antiSpoofRollingScore = null,
            antiSpoofThreshold = settings.antiSpoofThreshold,
            antiSpoofIndicatorPercent = null
        )

        val channel = Channel<RawAudioChunk>(capacity = Channel.UNLIMITED)
        chunkChannel = channel

        timerJob = scope.launch {
            while (isActive) {
                delay(1000L)
                _state.update { s ->
                    if (!s.isActive) return@update s
                    val nextElapsed = s.elapsedSec + 1
                    val progress = (nextElapsed / 6f).coerceIn(0f, 1f)
                    val shouldReveal = s.verdictRevealed || s.chunksProcessed >= 1
                    s.copy(
                        elapsedSec = nextElapsed,
                        warmupProgress = progress,
                        verdictRevealed = shouldReveal
                    )
                }
            }
        }

        workerJob = scope.launch {
            for (chunk in channel) {
                // Keep live analysis fresh: if network backed up > 2 chunks, skip stale middle chunks
                val queued = _state.value.chunksQueued
                if (queued > 3) {
                    Log.w(TAG, "Skipping stale chunk #${chunk.chunkIndex} (queue=$queued) to keep live sync")
                    _state.update { it.copy(chunksQueued = (it.chunksQueued - 1).coerceAtLeast(0)) }
                    continue
                }
                try {
                    processChunk(chunk)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Chunk #${chunk.chunkIndex} processing error; continuing", e)
                } finally {
                    _state.update { it.copy(chunksQueued = (it.chunksQueued - 1).coerceAtLeast(0)) }
                }
            }
        }
    }

    fun submitChunk(chunk: RawAudioChunk) {
        val ch = chunkChannel ?: return
        _state.update { it.copy(chunksQueued = it.chunksQueued + 1) }
        ch.trySend(chunk)
    }

    suspend fun stopSessionAndSave(): CallRecordEntity? {
        val snapshot = _state.value
        stopJobsOnly()
        _state.update { it.copy(isActive = false) }

        if (!snapshot.isActive && snapshot.elapsedSec < 2) return null

        val finalVerdict = if (snapshot.verdictRevealed) snapshot.riskLevel else RiskLevel.SAFE
        val finalConfidence = if (snapshot.verdictRevealed) snapshot.confidencePercent else 45

        val entity = CallRecordEntity(
            contactName = snapshot.contactName.ifBlank { snapshot.phoneNumber.ifBlank { "غير معروف" } },
            phoneNumber = snapshot.phoneNumber,
            isDemo = snapshot.isDemo,
            startedAt = if (sessionStartTimeMs > 0) sessionStartTimeMs else System.currentTimeMillis(),
            durationSec = snapshot.elapsedSec.coerceAtLeast(snapshot.chunksProcessed * 5),
            finalVerdict = finalVerdict.name,
            finalConfidence = finalConfidence,
            speakerSimilarity = snapshot.speakerSimilarityPercent,
            syntheticPercent = snapshot.syntheticPercent,
            scamPercent = snapshot.scamPercent,
            highestRiskTimestampSec = highestRiskMoment?.timestampSec,
            highestRiskScore = highestRiskMoment?.riskScore,
            highestRiskVerdict = highestRiskMoment?.verdict?.name,
            highestRiskReasonAr = highestRiskMoment?.reasonAr,
            highestRiskReasonEn = highestRiskMoment?.reasonEn,
            reasonsArJson = CallRecordEntity.stringListToJson(snapshot.reasonsAr),
            reasonsEnJson = CallRecordEntity.stringListToJson(snapshot.reasonsEn),
            timelineNotesJson = LiveNote.listToJson(snapshot.notes)
        )
        callRecordDao.insert(entity)
        return entity
    }

    private fun stopJobsOnly() {
        modulateAnalyzer.stopSession()
        timerJob?.cancel()
        timerJob = null
        chunkChannel?.close()
        chunkChannel = null
        workerJob?.cancel()
        workerJob = null
    }

    private suspend fun processChunk(chunk: RawAudioChunk) {
        // 1. Check raw signal level (detect silenced microphone / speaker off)
        val rawRmsDb = FftMath.computeRmsDb(chunk.pcm16)
        if (rawRmsDb < -72f) {
            silentStreakCount++
            if (silentStreakCount >= 2) {
                _state.update {
                    it.copy(
                        chunksProcessed = it.chunksProcessed + 1,
                        warningBannerAr = if (isFarEndCapture) {
                            "مفيش صوت واصل من المكالمة عبر Shizuku — اتأكد إن Shizuku لسه شغّال وإن الصلاحية متاحة لأمان"
                        } else {
                            "لا يمكن تحليل صوت الطرف الآخر بوضوح بدون مكبر الصوت — أمان يفعّله تلقائياً للتحليل"
                        },
                        warningBannerEn = if (isFarEndCapture) {
                            "No call audio is arriving through Shizuku - check that Shizuku is still running and that Aman still has the grant"
                        } else {
                            "The far-end voice cannot be analyzed clearly without speakerphone - Aman enables it automatically for analysis"
                        }
                    )
                }
            } else {
                _state.update { it.copy(chunksProcessed = it.chunksProcessed + 1) }
            }
            return
        }
        silentStreakCount = 0

        // 2. Keep raw audio for Modulate & denoise a separate copy for voiceprint extraction
        val denoisedPcm = denoiser.denoise(chunk.pcm16, chunk.sampleRate)
        val probeProfile = verifier.extractVoiceprint(denoisedPcm, chunk.sampleRate)

        val noisyWarningAr: String?
        val noisyWarningEn: String?
        if (probeProfile.snrEstimateDb < 4.0f && probeProfile.voicedDurationSec < 0.7f) {
            noisyWarningAr = "ضوضاء مرتفعة حولك — قد تقل دقة التحليل مؤقتاً"
            noisyWarningEn = "High background noise — estimate accuracy may be reduced"
        } else {
            noisyWarningAr = null
            noisyWarningEn = null
        }

        // 3. On-device AASIST-L anti-spoofing ONNX detector on RAW chunk audio (NO NoiseSuppressor/AEC/AGC)
        //    Takes most recent 64,600 samples and skips if quality gate marks chunk unusable.
        val antiSpoofChunkResult = antiSpoofDetector.analyzeRawChunk(
            rawPcm16 = chunk.pcm16,
            snrEstimateDb = probeProfile.snrEstimateDb
        )
        antiSpoofRolling.addScore(antiSpoofChunkResult.score)
        val rollingDetectorScore = antiSpoofRolling.averageScore()

        // 4. On-device acoustic synthetic-voice forensic hint (jitter + F0 smoothness + flatness)
        val localSynthHint = computeLocalAcousticSyntheticHint(probeProfile)

        // 5. Speaker verification (rolling 6-chunk average)
        val enrolled = enrolledVoiceprint
        var currentSimilarityAvg: Int? = null
        if (enrolled != null && probeProfile.voicedDurationSec >= 0.4f) {
            val match = verifier.compareVoiceprints(enrolled, probeProfile)
            pushRolling(rollingSimilarity, match.similarityPercent.toFloat(), maxSize = 6)
            currentSimilarityAvg = rollingSimilarity.average().roundToInt().coerceIn(5, 96)
        } else if (rollingSimilarity.isNotEmpty()) {
            currentSimilarityAvg = rollingSimilarity.average().roundToInt().coerceIn(5, 96)
        }

        // 5. Modulate streaming synthetic-voice analysis on the live call audio
        var aiUnavailable = false
        var aiAnalyzingNow = _state.value.aiAnalyzing
        var aiBannerAr: String? = null
        var aiBannerEn: String? = null
        val newReasonsAr = mutableListOf<String>()
        val newReasonsEn = mutableListOf<String>()
        val generatedNotes = mutableListOf<LiveNote>()
        var chunkPeakScam = 0f
        var chunkPeakSynth = 0f

        if (currentSettings.aiConsentGranted) {
            when (
                val outcome = modulateAnalyzer.analyzeRawChunk(
                    rawPcm16 = chunk.pcm16,
                    sampleRate = chunk.sampleRate
                )
            ) {
                is ModulateAnalysisOutcome.Success -> {
                    val res = outcome.result
                    aiAnalyzingNow = res.awaitingFirstFrame
                    rollingSummary = res.updatedSummary.ifBlank { rollingSummary }

                    // Deterministic Arabic/English transcript scam phrase cross-check
                    val matchedScamCue = detectTranscriptScamCue(res.transcript)
                    val boostedScam = if (matchedScamCue != null) {
                        maxOf(res.scamProbability, 0.72f)
                    } else {
                        res.scamProbability
                    }

                    // Use Modulate synthetic estimate; keep local speaker matching as identity signal
                    val blendedChunkSynth = if (probeProfile.voicedDurationSec >= 1.2f) {
                        (0.82f * res.syntheticProbability + 0.18f * localSynthHint).coerceIn(0f, 0.95f)
                    } else {
                        res.syntheticProbability
                    }

                    chunkPeakScam = boostedScam
                    chunkPeakSynth = blendedChunkSynth

                    if (res.audioQualityIssue != "SILENT") {
                        pushRolling(rollingSynthetic, blendedChunkSynth, maxSize = 6)
                        pushRolling(rollingScam, boostedScam, maxSize = 6)
                    }

                    if (matchedScamCue != null && res.reasonsAr.none { it.contains(matchedScamCue.take(8)) }) {
                        newReasonsAr.add(matchedScamCue)
                    }
                    newReasonsAr.addAll(res.reasonsAr)
                    newReasonsEn.addAll(res.reasonsEn)

                    val noteCount = maxOf(res.notesAr.size, res.notesEn.size)
                    for (i in 0 until noteCount) {
                        val ar = res.notesAr.getOrElse(i) { res.notesEn.getOrElse(i) { "" } }
                        val en = res.notesEn.getOrElse(i) { ar }
                        if (ar.isNotBlank()) {
                            val noteSev = when {
                                boostedScam >= 0.65f || blendedChunkSynth >= 0.70f -> RiskLevel.DANGER
                                boostedScam >= 0.35f || blendedChunkSynth >= 0.45f -> RiskLevel.SUSPICIOUS
                                else -> RiskLevel.SAFE
                            }
                            generatedNotes.add(
                                LiveNote(
                                    id = "note_${++noteCounter}",
                                    timestampSec = chunk.timestampSec,
                                    textAr = ar,
                                    textEn = en,
                                    severity = noteSev
                                )
                            )
                        }
                    }
                    if (generatedNotes.isEmpty() && matchedScamCue != null) {
                        generatedNotes.add(
                            LiveNote(
                                id = "note_${++noteCounter}",
                                timestampSec = chunk.timestampSec,
                                textAr = matchedScamCue,
                                textEn = "Scam phrase detected in call speech",
                                severity = RiskLevel.DANGER
                            )
                        )
                    }
                }
                is ModulateAnalysisOutcome.Unavailable -> {
                    aiUnavailable = true
                    aiAnalyzingNow = false
                    aiBannerAr = outcome.reasonAr
                    aiBannerEn = outcome.reasonEn
                    if (probeProfile.voicedDurationSec >= 1.2f) {
                        pushRolling(rollingSynthetic, localSynthHint, maxSize = 6)
                    }
                }
            }
        } else {
            aiUnavailable = true
            aiAnalyzingNow = false
            aiBannerAr = "التحليل السحابي متوقف — التحليل الصوتي المحلي نشط"
            aiBannerEn = "Cloud AI paused — local voice analysis active"
            if (probeProfile.voicedDurationSec >= 1.2f) {
                pushRolling(rollingSynthetic, localSynthHint, maxSize = 6)
            }
        }

        // Local speaker-match trend note after warmup
        if (currentSimilarityAvg != null && chunk.timestampSec >= 20) {
            val prev = previousSimilarityAvg
            if (prev != null && currentSimilarityAvg - prev >= 12) {
                generatedNotes.add(
                    LiveNote(
                        id = "note_${++noteCounter}",
                        timestampSec = chunk.timestampSec,
                        textAr = "تحسّن تطابق الصوت ($currentSimilarityAvg%)",
                        textEn = "Voice match improved ($currentSimilarityAvg%)",
                        severity = RiskLevel.SAFE
                    )
                )
            } else if (prev != null && prev - currentSimilarityAvg >= 14 && currentSimilarityAvg < 52) {
                generatedNotes.add(
                    LiveNote(
                        id = "note_${++noteCounter}",
                        timestampSec = chunk.timestampSec,
                        textAr = "انخفاض تطابق الصوت مع البصمة ($currentSimilarityAvg%)",
                        textEn = "Voice similarity dropped ($currentSimilarityAvg%)",
                        severity = RiskLevel.SUSPICIOUS
                    )
                )
            }
            previousSimilarityAvg = currentSimilarityAvg
        }

        // 6. Fuse signals with recency weighting & enforce calibration rule for AntiSpoofDetector
        val baseAvgSynth = if (rollingSynthetic.isNotEmpty()) weightedRecentAverage(rollingSynthetic) else localSynthHint
        val avgScam = if (rollingScam.isNotEmpty()) weightedRecentAverage(rollingScam) else 0.04f
        val peakScam = rollingScam.maxOrNull() ?: avgScam
        val effectiveScam = (0.50f * avgScam + 0.50f * peakScam).coerceIn(0f, 0.95f)

        val calibratedThreshold = currentSettings.antiSpoofThreshold
        val fusion = AntiSpoofConfig.fuseVerdictWithCalibrationRule(
            baseSyntheticIndicator = baseAvgSynth,
            effectiveScamIndicator = effectiveScam,
            speakerSimilarityPercent = currentSimilarityAvg,
            detectorRollingScore = rollingDetectorScore,
            calibratedThreshold = calibratedThreshold,
            sensitivity = currentSettings.sensitivity,
            aiUnavailable = aiUnavailable
        )
        val avgSynth = fusion.combinedSyntheticIndicator
        val fusedRisk = fusion.fusedRiskScore
        val computedVerdict = fusion.verdict

        val (suspiciousThreshold, dangerThreshold) = when (currentSettings.sensitivity) {
            SensitivityLevel.LOW -> 0.52f to 0.76f
            SensitivityLevel.BALANCED -> 0.40f to 0.65f
            SensitivityLevel.HIGH -> 0.30f to 0.54f
        }

        val chunkSupport = ((_state.value.chunksProcessed + 1) / 4f).coerceIn(0.48f, 1f)
        val distanceFromBorder = when (computedVerdict) {
            RiskLevel.DANGER -> ((fusedRisk - dangerThreshold) / (1f - dangerThreshold)).coerceIn(0f, 1f)
            RiskLevel.SUSPICIOUS -> 0.58f
            else -> ((suspiciousThreshold - fusedRisk) / suspiciousThreshold).coerceIn(0f, 1f)
        }
        val confidence = ((58f + distanceFromBorder * 34f) * chunkSupport).roundToInt().coerceIn(45, 95)

        val contactLabel = _state.value.contactName
        val combinedReasonsAr = buildList {
            if (currentSimilarityAvg != null && currentSimilarityAvg < 52) {
                add("تشابه الصوت مع $contactLabel منخفض ($currentSimilarityAvg%)")
            } else if (currentSimilarityAvg != null && currentSimilarityAvg >= 70 && computedVerdict == RiskLevel.SAFE) {
                add("تطابق الصوت مع $contactLabel طبيعي ($currentSimilarityAvg%)")
            }
            if (fusion.detectorSpoofIndicator != null && fusion.detectorSpoofIndicator >= 0.62f) {
                add("مؤشر الكاشف يشير لاحتمال صوت مُركّب (${(fusion.detectorSpoofIndicator * 100f).roundToInt()}%)")
            }
            addAll(newReasonsAr)
            if (isEmpty() && computedVerdict == RiskLevel.SAFE) {
                add("النبرة وإيقاع الكلام طبيعيان")
            }
        }.distinct().take(3)

        val combinedReasonsEn = buildList {
            if (currentSimilarityAvg != null && currentSimilarityAvg < 52) {
                add("Low voice match to $contactLabel ($currentSimilarityAvg%)")
            } else if (currentSimilarityAvg != null && currentSimilarityAvg >= 70 && computedVerdict == RiskLevel.SAFE) {
                add("Voice matches $contactLabel ($currentSimilarityAvg%)")
            }
            if (fusion.detectorSpoofIndicator != null && fusion.detectorSpoofIndicator >= 0.62f) {
                add("Detector indicator suggests synthetic voice cues (${(fusion.detectorSpoofIndicator * 100f).roundToInt()}%)")
            }
            addAll(newReasonsEn)
            if (isEmpty() && computedVerdict == RiskLevel.SAFE) {
                add("Voice cadence and prosody sound natural")
            }
        }.distinct().take(3)

        val currentHighest = highestRiskMoment
        if (currentHighest == null || fusedRisk > currentHighest.riskScore) {
            highestRiskMoment = HighestRiskMoment(
                timestampSec = chunk.timestampSec,
                riskScore = fusedRisk,
                verdict = computedVerdict,
                reasonAr = combinedReasonsAr.firstOrNull() ?: "تقييم المكالمة",
                reasonEn = combinedReasonsEn.firstOrNull() ?: "Peak call risk estimate"
            )
        }

        // Reveal at ~20s, OR immediately at >= 10s if an unmistakable high-risk scam/clone occurs
        val earlyCriticalDanger = chunk.timestampSec >= 0 &&
            (chunkPeakScam >= 0.78f || (chunkPeakScam >= 0.48f && chunkPeakSynth >= 0.78f))
        val shouldReveal = _state.value.verdictRevealed ||
            chunk.timestampSec >= 0 || // show the verdict as soon as the first chunk is analyzed
            earlyCriticalDanger
        val effectiveVerdict = if (shouldReveal) computedVerdict else RiskLevel.LISTENING

        var escalated = false
        if (shouldReveal && previousRevealedVerdict != RiskLevel.LISTENING &&
            effectiveVerdict.severityRank > previousRevealedVerdict.severityRank
        ) {
            escalated = true
            triggerRiskVibration(effectiveVerdict)
        } else if (shouldReveal && previousRevealedVerdict == RiskLevel.LISTENING &&
            effectiveVerdict.severityRank >= RiskLevel.SUSPICIOUS.severityRank
        ) {
            escalated = true
            triggerRiskVibration(effectiveVerdict)
        }
        if (shouldReveal) {
            previousRevealedVerdict = effectiveVerdict
        }

        _state.update { s ->
            val updatedNotes = if (currentSettings.liveNotesEnabled && generatedNotes.isNotEmpty()) {
                (s.notes + generatedNotes).takeLast(30)
            } else {
                s.notes
            }
            s.copy(
                elapsedSec = maxOf(s.elapsedSec, chunk.timestampSec),
                warmupProgress = if (shouldReveal) 1f else (maxOf(s.elapsedSec, chunk.timestampSec) / 20f).coerceIn(0f, 1f),
                verdictRevealed = shouldReveal,
                riskLevel = effectiveVerdict,
                confidencePercent = confidence,
                speakerSimilarityPercent = currentSimilarityAvg,
                syntheticPercent = (avgSynth * 100f).roundToInt().coerceIn(2, 95),
                scamPercent = (effectiveScam * 100f).roundToInt().coerceIn(0, 95),
                reasonsAr = combinedReasonsAr,
                reasonsEn = combinedReasonsEn,
                notes = updatedNotes,
                warningBannerAr = captureNoticeAr ?: (noisyWarningAr ?: aiBannerAr),
                warningBannerEn = captureNoticeEn ?: (noisyWarningEn ?: aiBannerEn),
                chunksProcessed = s.chunksProcessed + 1,
                aiAnalyzing = aiAnalyzingNow,
                aiUnavailableNotice = aiUnavailable,
                activeAntiSpoofEngine = antiSpoofDetector.engineName,
                antiSpoofModelLoaded = antiSpoofDetector.isModelLoaded,
                antiSpoofRollingScore = rollingDetectorScore,
                antiSpoofThreshold = calibratedThreshold,
                antiSpoofIndicatorPercent = fusion.detectorSpoofIndicator?.let { (it * 100f).roundToInt().coerceIn(1, 99) },
                escalationTriggerCount = if (escalated) s.escalationTriggerCount + 1 else s.escalationTriggerCount,
                highestRiskMoment = highestRiskMoment,
                rollingSummary = rollingSummary
            )
        }
    }

    /**
     * Pure-Kotlin local forensic estimate of over-smoothed synthetic voices using
     * micro-pitch jitter, F0 variance, and spectral flatness. Conservative to avoid false alarms.
     */
    private fun computeLocalAcousticSyntheticHint(p: VoiceprintProfile): Float {
        if (p.voicedDurationSec < 1.0f || p.f0MeanHz < 75f) return 0.12f
        var score = 0.08f
        // Unnaturally smooth pitch (AI TTS often has very low jitter & flat F0 std)
        if (p.pitchJitterPercent < 0.45f) score += 0.22f
        else if (p.pitchJitterPercent < 0.70f) score += 0.09f
        if (p.f0StdHz < 8.5f) score += 0.18f
        else if (p.f0StdHz < 12f) score += 0.07f
        // Over-uniform amplitude envelope (low shimmer)
        if (p.amplitudeShimmerPercent < 1.6f) score += 0.12f
        // Metallic / noisy vocoder flatness anomaly
        if (p.spectralFlatness > 0.36f && p.snrEstimateDb > 12f) score += 0.12f
        return score.coerceIn(0.05f, 0.72f)
    }

    private fun detectTranscriptScamCue(transcript: String): String? {
        if (transcript.isBlank()) return null
        val lower = transcript.lowercase()
        return highRiskScamPatterns.firstOrNull { (needle, _) ->
            lower.contains(needle)
        }?.second
    }

    private fun weightedRecentAverage(queue: ArrayDeque<Float>): Float {
        if (queue.isEmpty()) return 0f
        var weightedSum = 0f
        var weightTotal = 0f
        queue.forEachIndexed { idx, value ->
            val w = 1f + idx * 0.35f // newer chunks weigh more
            weightedSum += value * w
            weightTotal += w
        }
        return weightedSum / weightTotal.coerceAtLeast(1f)
    }

    private fun pushRolling(queue: ArrayDeque<Float>, value: Float, maxSize: Int) {
        if (queue.size >= maxSize) queue.removeFirst()
        queue.addLast(value)
    }

    private fun triggerRiskVibration(verdict: RiskLevel) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return

            val pattern = if (verdict == RiskLevel.DANGER) {
                longArrayOf(0, 220, 120, 260, 120, 320)
            } else {
                longArrayOf(0, 180, 140, 180)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        } catch (_: Exception) {
        }
    }
}
