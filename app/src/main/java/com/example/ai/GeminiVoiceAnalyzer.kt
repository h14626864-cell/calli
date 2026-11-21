package com.example.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.audio.FftMath
import com.example.audio.WavEncoder
import com.example.model.VoiceprintProfile
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

data class GeminiChunkResult(
    val syntheticProbability: Float,
    val scamProbability: Float,
    val transcript: String,
    val reasonsAr: List<String>,
    val reasonsEn: List<String>,
    val notesAr: List<String>,
    val notesEn: List<String>,
    val updatedSummary: String,
    val audioQualityIssue: String
)

sealed interface GeminiAnalysisOutcome {
    data class Success(val result: GeminiChunkResult) : GeminiAnalysisOutcome
    data class Unavailable(val reasonAr: String, val reasonEn: String) : GeminiAnalysisOutcome
}

class GeminiVoiceAnalyzer(private val context: Context) {

    companion object {
        private const val TAG = "GeminiVoiceAnalyzer"
        private const val MODEL_NAME = "gemini-3.8-flash"
        private const val INFERENCE_TIMEOUT_MS = 20_000L
    }

    private val chunkSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "synthetic_probability" to Schema.double(
                    description = "Estimated probability 0.0..0.95 that the voice is AI-cloned/TTS/voice-converted. Keep <= 0.25 for normal human voices even over noisy/compressed phone speakers. Never return 1.0."
                ),
                "scam_probability" to Schema.double(
                    description = "Estimated probability 0.0..0.95 of phone scam, impersonation, or social-engineering intent across this chunk and cumulative context."
                ),
                "transcript" to Schema.string(
                    description = "Accurate verbatim transcript of speech heard in this 5s chunk in its spoken dialect (Egyptian Arabic, Gulf, Levantine, MSA, or English), or empty if no intelligible speech."
                ),
                "reasons_ar" to Schema.array(
                    items = Schema.string(),
                    description = "0 to 3 concise natural Arabic reasons (max 8 words each) explaining real synthetic voice cues or scam tactics observed."
                ),
                "reasons_en" to Schema.array(
                    items = Schema.string(),
                    description = "0 to 3 concise natural English reasons (max 8 words each) explaining real synthetic voice cues or scam tactics observed."
                ),
                "notes_ar" to Schema.array(
                    items = Schema.string(),
                    description = "0 to 2 brief calm factual Arabic timeline notes (e.g. 'طلب تحويل على فودافون كاش', 'ذكر أنه يتصل من رقم جديد'). Empty if ordinary chat."
                ),
                "notes_en" to Schema.array(
                    items = Schema.string(),
                    description = "0 to 2 brief calm factual English timeline notes (e.g. 'Requested urgent transfer'). Empty if ordinary chat."
                ),
                "updated_summary" to Schema.string(
                    description = "Compact 1-2 sentence rolling summary combining prior context with new facts from this chunk."
                ),
                "audio_quality_issue" to Schema.enumeration(
                    values = listOf("NONE", "SILENT", "NOISY", "UNCLEAR"),
                    description = "Audio quality assessment for this 5-second chunk."
                )
            )
        )
    }

    private val model by lazy {
        val config = generationConfig {
            responseMimeType = "application/json"
            responseSchema = chunkSchema
            temperature = 0.15f
        }
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = config
        )
    }

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Pure linear gain normalization for quiet speakerphone pickup so Gemini clearly hears
     * breaths, subtle vocoder artifacts, and Arabic dialects without altering waveform shape.
     */
    private fun normalizeQuietAudioLinearly(pcm: ShortArray): ShortArray {
        val rmsDb = FftMath.computeRmsDb(pcm)
        if (rmsDb >= -15f || rmsDb < -54f) return pcm

        var peak = 1
        for (s in pcm) {
            val a = abs(s.toInt())
            if (a > peak) peak = a
        }
        // Bring RMS gently toward -14 dBFS while guaranteeing peak never clips (< 0.88 full-scale)
        val desiredGain = 10.0.pow((-14.0 - rmsDb) / 20.0).toFloat()
        val maxSafeGain = (28800f / peak).coerceAtLeast(1f)
        val gain = minOf(desiredGain, maxSafeGain, 8f)
        if (gain <= 1.15f) return pcm

        return ShortArray(pcm.size) { i ->
            (pcm[i] * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    suspend fun analyzeRawChunk(
        rawPcm16: ShortArray,
        sampleRate: Int,
        chunkIndex: Int,
        elapsedSec: Int,
        contactName: String,
        speakerSimilarityPercent: Int?,
        probeMetrics: VoiceprintProfile?,
        previousSummary: String
    ): GeminiAnalysisOutcome {
        if (!isNetworkAvailable()) {
            return GeminiAnalysisOutcome.Unavailable(
                reasonAr = "لا يوجد اتصال بالإنترنت — التحليل مستمر بالبصمة الصوتية المحلية فقط",
                reasonEn = "No internet — continuing with local voiceprint analysis only"
            )
        }

        val preparedPcm = normalizeQuietAudioLinearly(rawPcm16)
        val wavBytes = WavEncoder.encodePcm16ToWav(preparedPcm, sampleRate = sampleRate, channels = 1)

        val prompt = buildString {
            appendLine("You are Aman (أمان), a forensic real-time phone call anti-scam and AI voice-clone analyzer.")
            appendLine("Analyze this 5-second raw call audio chunk (chunk #$chunkIndex at ${elapsedSec}s).")
            if (contactName.isNotBlank()) {
                appendLine("Caller label / claimed identity: \"$contactName\".")
            }
            if (speakerSimilarityPercent != null) {
                appendLine("On-device telephony voiceprint similarity to saved contact: $speakerSimilarityPercent%.")
            }
            if (probeMetrics != null && probeMetrics.voicedDurationSec > 0.3f) {
                appendLine(
                    "Local acoustic telemetry: F0=${probeMetrics.f0MeanHz.toInt()}Hz (std=${probeMetrics.f0StdHz.toInt()}Hz), " +
                        "jitter=${"%.2f".format(probeMetrics.pitchJitterPercent)}%, " +
                        "shimmer=${"%.1f".format(probeMetrics.amplitudeShimmerPercent)}%, " +
                        "SNR=${probeMetrics.snrEstimateDb.toInt()}dB, voiced=${"%.1f".format(probeMetrics.voicedDurationSec)}s."
                )
            }
            if (previousSummary.isNotBlank()) {
                appendLine("Accumulated call context so far: \"$previousSummary\"")
            } else {
                appendLine("Accumulated call context so far: (call just started)")
            }
            appendLine()
            appendLine("TASK 1 — AI Voice-Clone / TTS / Voice-Conversion Forensics:")
            appendLine("- Listen for GENUINE synthesis cues: unnaturally smooth pitch contour, missing natural breaths across long phrases, robotic/metallic neural vocoder buzz, unnatural Arabic/Egyptian dialect rhythm or mispronounced colloquial endings, sudden timbre shifts, or zero-floor digital silence gaps.")
            appendLine("- IMPORTANT ANTI-FALSE-POSITIVE RULE: Do NOT mistake ordinary cellular GSM/VoLTE compression, speakerphone room reverb, or background noise for AI synthesis. Normal human speech over a phone speaker should score <= 0.22 synthetic_probability.")
            appendLine()
            appendLine("TASK 2 — Arabic (Egyptian / Gulf / Levantine / MSA) & English Scam Detection:")
            appendLine("- Transcribe accurately what is spoken (including Egyptian Arabic colloquialisms).")
            appendLine("- Flag social-engineering red flags across this chunk + previous summary:")
            appendLine("  * Urgent money transfer requests: Vodafone Cash (فودافون كاش), InstaPay (إنستاباي), bank transfer (تحويل بنكي), e-wallet, gift cards.")
            appendLine("  * OTP / verification code harvesting: 'ابعتلي الكود اللي وصلك في رسالة', 'رقم التفعيل', 'بيانات الكارت / CVV', fake Central Bank / bank employee.")
            appendLine("  * Impersonation & secrecy: 'ده رقمي الجديد', 'متقولش لحد / لا تخبر أحداً', fake car accident / police station / hospital emergency needing immediate cash.")
            appendLine("  * Pressure, threats, or refusing to answer personal verification questions.")
            appendLine()
            appendLine("CALIBRATION & STYLE RULES:")
            appendLine("- Never return 1.0; cap probabilities at 0.95 (always a probabilistic estimate).")
            appendLine("- If audio is silent/garbled/pure noise, set audio_quality_issue accordingly and keep synthetic_probability <= 0.15 and scam_probability <= 0.10.")
            appendLine("- Keep reasons_ar and notes_ar short, natural, and clear in Arabic (not robotic).")
            appendLine("- Only emit notes_ar/notes_en when something genuinely informative happened (e.g., money request, new number claim, urgency, OTP request, or voice anomaly).")
        }

        return try {
            val response = withTimeout(INFERENCE_TIMEOUT_MS) {
                model.generateContent(
                    content {
                        inlineData(bytes = wavBytes, mimeType = "audio/wav")
                        text(prompt)
                    }
                )
            }
            val jsonText = response.text
                ?: return GeminiAnalysisOutcome.Unavailable(
                    reasonAr = "استجابة فارغة من محرك التحليل — جاري متابعة المكالمة",
                    reasonEn = "Empty AI response — skipped chunk and continuing"
                )
            val parsed = parseChunkJson(jsonText, previousSummary)
            GeminiAnalysisOutcome.Success(parsed)
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "Chunk #$chunkIndex timed out after ${INFERENCE_TIMEOUT_MS}ms", e)
            GeminiAnalysisOutcome.Unavailable(
                reasonAr = "بطء مؤقت في الشبكة — تم تجاوز مقطع ومتابعة التحليل",
                reasonEn = "Network latency — skipped slow chunk and continuing"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini audio chunk #$chunkIndex failed", e)
            GeminiAnalysisOutcome.Unavailable(
                reasonAr = "تعذر الاتصال بالتحليل السحابي مؤقتاً — التحليل المحلي نشط",
                reasonEn = "Cloud AI temporarily unavailable — local analysis active"
            )
        }
    }

    private fun parseChunkJson(jsonText: String, fallbackSummary: String): GeminiChunkResult {
        val obj = JSONObject(jsonText)
        val synth = obj.optDouble("synthetic_probability", 0.12).toFloat().coerceIn(0f, 0.95f)
        val scam = obj.optDouble("scam_probability", 0.05).toFloat().coerceIn(0f, 0.95f)
        val transcript = obj.optString("transcript", "").trim()
        val reasonsAr = obj.optJSONArray("reasons_ar").toCleanStrings()
        val reasonsEn = obj.optJSONArray("reasons_en").toCleanStrings()
        val notesAr = obj.optJSONArray("notes_ar").toCleanStrings()
        val notesEn = obj.optJSONArray("notes_en").toCleanStrings()
        val updatedSummary = obj.optString("updated_summary", "").ifBlank { fallbackSummary }
        val quality = obj.optString("audio_quality_issue", "NONE").uppercase()

        return GeminiChunkResult(
            syntheticProbability = synth,
            scamProbability = scam,
            transcript = transcript,
            reasonsAr = reasonsAr,
            reasonsEn = reasonsEn,
            notesAr = notesAr,
            notesEn = notesEn,
            updatedSummary = updatedSummary,
            audioQualityIssue = quality
        )
    }

    private fun JSONArray?.toCleanStrings(): List<String> {
        if (this == null) return emptyList()
        return (0 until length())
            .map { optString(it, "").trim() }
            .filter { it.isNotBlank() }
            .take(3)
    }
}
