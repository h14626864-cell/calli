package com.example.model

import org.json.JSONArray
import org.json.JSONObject

enum class AppLanguage(val code: String) {
    AR("ar"),
    EN("en");

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: AR
    }
}

enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    DARK("dark"),
    LIGHT("light");

    companion object {
        fun fromKey(key: String?): ThemeMode =
            entries.firstOrNull { it.key == key } ?: DARK
    }
}

enum class SensitivityLevel(val key: String) {
    LOW("low"),
    BALANCED("balanced"),
    HIGH("high");

    companion object {
        fun fromKey(key: String?): SensitivityLevel =
            entries.firstOrNull { it.key == key } ?: BALANCED
    }
}

enum class MicTestStatus(val key: String) {
    UNKNOWN("unknown"),
    SUPPORTED("supported"),
    SILENCED("silenced");

    companion object {
        fun fromKey(key: String?): MicTestStatus =
            entries.firstOrNull { it.key == key } ?: UNKNOWN
    }
}

enum class RiskLevel(val severityRank: Int) {
    LISTENING(0),
    SAFE(1),
    SUSPICIOUS(2),
    DANGER(3);

    companion object {
        fun fromName(name: String?): RiskLevel =
            entries.firstOrNull { it.name == name } ?: SAFE
    }
}

data class VoiceprintProfile(
    val mfccMean: List<Float>,
    val mfccVariance: List<Float>,
    val f0MeanHz: Float,
    val f0MinHz: Float,
    val f0MaxHz: Float,
    val f0StdHz: Float,
    val spectralCentroidHz: Float,
    val spectralRolloffHz: Float,
    val spectralFlatness: Float,
    val zeroCrossingRate: Float,
    val speakingRateSyllablesPerSec: Float,
    val pauseRatio: Float,
    val avgPauseDurationMs: Float,
    val rmsDb: Float,
    val voicedDurationSec: Float,
    val snrEstimateDb: Float,
    val pitchJitterPercent: Float = 1.6f,
    val amplitudeShimmerPercent: Float = 4.2f,
    val neuralEmbedding: List<Float> = emptyList()
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("mfccMean", JSONArray(mfccMean.map { it.toDouble() }))
        obj.put("mfccVariance", JSONArray(mfccVariance.map { it.toDouble() }))
        obj.put("f0MeanHz", f0MeanHz.toDouble())
        obj.put("f0MinHz", f0MinHz.toDouble())
        obj.put("f0MaxHz", f0MaxHz.toDouble())
        obj.put("f0StdHz", f0StdHz.toDouble())
        obj.put("spectralCentroidHz", spectralCentroidHz.toDouble())
        obj.put("spectralRolloffHz", spectralRolloffHz.toDouble())
        obj.put("spectralFlatness", spectralFlatness.toDouble())
        obj.put("zeroCrossingRate", zeroCrossingRate.toDouble())
        obj.put("speakingRateSyllablesPerSec", speakingRateSyllablesPerSec.toDouble())
        obj.put("pauseRatio", pauseRatio.toDouble())
        obj.put("avgPauseDurationMs", avgPauseDurationMs.toDouble())
        obj.put("rmsDb", rmsDb.toDouble())
        obj.put("voicedDurationSec", voicedDurationSec.toDouble())
        obj.put("snrEstimateDb", snrEstimateDb.toDouble())
        obj.put("pitchJitterPercent", pitchJitterPercent.toDouble())
        obj.put("amplitudeShimmerPercent", amplitudeShimmerPercent.toDouble())
        if (neuralEmbedding.isNotEmpty()) {
            obj.put("neuralEmbedding", JSONArray(neuralEmbedding.map { it.toDouble() }))
        }
        return obj.toString()
    }

    companion object {
        fun fromJson(json: String?): VoiceprintProfile? {
            if (json.isNullOrBlank()) return null
            return try {
                val obj = JSONObject(json)
                VoiceprintProfile(
                    mfccMean = obj.optJSONArray("mfccMean").toFloatList(),
                    mfccVariance = obj.optJSONArray("mfccVariance").toFloatList(),
                    f0MeanHz = obj.optDouble("f0MeanHz", 150.0).toFloat(),
                    f0MinHz = obj.optDouble("f0MinHz", 95.0).toFloat(),
                    f0MaxHz = obj.optDouble("f0MaxHz", 240.0).toFloat(),
                    f0StdHz = obj.optDouble("f0StdHz", 22.0).toFloat(),
                    spectralCentroidHz = obj.optDouble("spectralCentroidHz", 1400.0).toFloat(),
                    spectralRolloffHz = obj.optDouble("spectralRolloffHz", 3200.0).toFloat(),
                    spectralFlatness = obj.optDouble("spectralFlatness", 0.15).toFloat(),
                    zeroCrossingRate = obj.optDouble("zeroCrossingRate", 0.08).toFloat(),
                    speakingRateSyllablesPerSec = obj.optDouble("speakingRateSyllablesPerSec", 3.5).toFloat(),
                    pauseRatio = obj.optDouble("pauseRatio", 0.25).toFloat(),
                    avgPauseDurationMs = obj.optDouble("avgPauseDurationMs", 280.0).toFloat(),
                    rmsDb = obj.optDouble("rmsDb", -24.0).toFloat(),
                    voicedDurationSec = obj.optDouble("voicedDurationSec", 0.0).toFloat(),
                    snrEstimateDb = obj.optDouble("snrEstimateDb", 15.0).toFloat(),
                    pitchJitterPercent = obj.optDouble("pitchJitterPercent", 1.6).toFloat(),
                    amplitudeShimmerPercent = obj.optDouble("amplitudeShimmerPercent", 4.2).toFloat(),
                    neuralEmbedding = obj.optJSONArray("neuralEmbedding").toFloatList()
                )
            } catch (_: Exception) {
                null
            }
        }

        private fun JSONArray?.toFloatList(): List<Float> {
            if (this == null) return emptyList()
            return List(length()) { idx -> optDouble(idx, 0.0).toFloat() }
        }
    }
}

data class LiveNote(
    val id: String,
    val timestampSec: Int,
    val textAr: String,
    val textEn: String,
    val severity: RiskLevel = RiskLevel.LISTENING
) {
    fun formattedTimestamp(): String {
        val m = timestampSec / 60
        val s = timestampSec % 60
        return "%02d:%02d".format(m, s)
    }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestampSec", timestampSec)
        put("textAr", textAr)
        put("textEn", textEn)
        put("severity", severity.name)
    }

    companion object {
        fun listToJson(notes: List<LiveNote>): String {
            val arr = JSONArray()
            notes.forEach { arr.put(it.toJsonObject()) }
            return arr.toString()
        }

        fun listFromJson(json: String?): List<LiveNote> {
            if (json.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(json)
                List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    LiveNote(
                        id = o.optString("id", "n_$i"),
                        timestampSec = o.optInt("timestampSec", 0),
                        textAr = o.optString("textAr", ""),
                        textEn = o.optString("textEn", ""),
                        severity = RiskLevel.fromName(o.optString("severity", RiskLevel.SAFE.name))
                    )
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}

data class HighestRiskMoment(
    val timestampSec: Int,
    val riskScore: Float,
    val verdict: RiskLevel,
    val reasonAr: String,
    val reasonEn: String
)

data class DeviceContact(
    val contactKey: String,
    val displayName: String,
    val phoneNumber: String,
    val normalizedPhone: String,
    val isProtected: Boolean = false,
    val hasVoiceprint: Boolean = false,
    val enrolledAt: Long? = null,
    val sampleDurationSec: Int = 0,
    val voiceprint: VoiceprintProfile? = null
)

data class CallSummaryRecord(
    val id: Long,
    val contactName: String,
    val phoneNumber: String,
    val isDemo: Boolean,
    val startedAt: Long,
    val durationSec: Int,
    val finalVerdict: RiskLevel,
    val finalConfidence: Int,
    val speakerSimilarity: Int?,
    val syntheticPercent: Int,
    val scamPercent: Int,
    val highestRiskMoment: HighestRiskMoment?,
    val reasonsAr: List<String>,
    val reasonsEn: List<String>,
    val timelineNotes: List<LiveNote>
)

data class AmanSettings(
    val language: AppLanguage = AppLanguage.AR,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val familySafeWord: String = "",
    val sensitivity: SensitivityLevel = SensitivityLevel.BALANCED,
    val liveNotesEnabled: Boolean = true,
    val aiConsentGranted: Boolean = true,
    val micTestStatus: MicTestStatus = MicTestStatus.UNKNOWN,
    val firstRunBannerDismissed: Boolean = false,
    val antiSpoofThreshold: Float? = null // null = not calibrated yet
)

data class TestLabClip(
    val id: Long,
    val fileName: String,
    val filePath: String,
    val isRealHuman: Boolean, // true = Real human, false = AI voice
    val toolOrPhoneNote: String = "",
    val durationSec: Int = 10,
    val detectorScore: Float? = null,
    val rmsDb: Float = -24f,
    val clipped: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

data class LiveCallUiState(
    val isActive: Boolean = false,
    val isDemo: Boolean = false,
    val contactName: String = "",
    val phoneNumber: String = "",
    val hasEnrolledVoiceprint: Boolean = false,
    val elapsedSec: Int = 0,
    val warmupProgress: Float = 0f,
    val verdictRevealed: Boolean = false,
    val riskLevel: RiskLevel = RiskLevel.LISTENING,
    val confidencePercent: Int = 0,
    val speakerSimilarityPercent: Int? = null,
    val syntheticPercent: Int = 0,
    val scamPercent: Int = 0,
    val reasonsAr: List<String> = emptyList(),
    val reasonsEn: List<String> = emptyList(),
    val notes: List<LiveNote> = emptyList(),
    val liveAmplitudes: List<Float> = List(28) { 0.08f },
    val isSpeakerOn: Boolean = false,
    val audioSourceLabel: String = "VOICE_RECOGNITION",
    val warningBannerAr: String? = null,
    val warningBannerEn: String? = null,
    val chunksProcessed: Int = 0,
    val chunksQueued: Int = 0,
    val aiUnavailableNotice: Boolean = false,
    val aiAnalyzing: Boolean = false,
    val activeDenoiserEngine: String = "DSP",
    val activeVerifierEngine: String = "DSP",
    val activeAntiSpoofEngine: String = "ONNX AASIST-L",
    val antiSpoofModelLoaded: Boolean = false,
    val antiSpoofRollingScore: Float? = null,
    val antiSpoofThreshold: Float? = null,
    val antiSpoofIndicatorPercent: Int? = null,
    val escalationTriggerCount: Int = 0,
    val highestRiskMoment: HighestRiskMoment? = null,
    val rollingSummary: String = ""
)

enum class SimSelectionMode(val key: String) {
    ASK_EVERY_TIME("ask"),
    SIM_1("sim1"),
    SIM_2("sim2");

    companion object {
        fun fromKey(key: String?): SimSelectionMode =
            entries.firstOrNull { it.key == key } ?: ASK_EVERY_TIME
    }
}

/**
 * Converts Arabic-Indic (٠-٩) and Eastern Arabic (۰-۹) digits to ASCII 0-9,
 * and strips invisible RTL/LTR directional marks, spaces, and formatting punctuation
 * so TelecomManager.placeCall and Intent.ACTION_CALL never fail on formatted contact numbers.
 */
fun sanitizeDialableNumber(raw: String): String {
    if (raw.isBlank()) return ""
    val sb = StringBuilder(raw.length)
    for (ch in raw) {
        when (ch) {
            in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
            in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
            in '0'..'9', '+', '*', '#', ',', ';' -> sb.append(ch)
        }
    }
    return sb.toString()
}

fun normalizePhoneNumber(raw: String): String {
    val sanitized = sanitizeDialableNumber(raw)
    val digits = sanitized.filter { it in '0'..'9' || it == '+' }
    return if (digits.length > 9) digits.takeLast(9) else digits
}

fun formatDurationMMSS(seconds: Int): String {
    val clamped = seconds.coerceAtLeast(0)
    val m = clamped / 60
    val s = clamped % 60
    return "%02d:%02d".format(m, s)
}
