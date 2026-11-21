package com.example.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import com.example.audio.AcousticFeatureExtractor
import com.example.model.VoiceprintProfile
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

data class SpeakerMatchResult(
    val similarityPercent: Int,
    val mfccScore: Float,
    val pitchScore: Float,
    val spectralScore: Float,
    val prosodyScore: Float,
    val usedNeuralEmbedding: Boolean
)

/**
 * Swappable speaker verification interface.
 * Implement with ONNX ECAPA-TDNN or pure-Kotlin MFCC + F0 + Spectral + Prosody verifier.
 */
interface SpeakerVerifier {
    val engineName: String
    val isNeuralModelLoaded: Boolean
    fun extractVoiceprint(pcm16: ShortArray, sampleRate: Int = 16000): VoiceprintProfile
    fun compareVoiceprints(enrolled: VoiceprintProfile, probe: VoiceprintProfile): SpeakerMatchResult
    fun release() {}
}

/**
 * Pure Kotlin local voiceprint verifier comparing:
 * - 13 MFCC mean/variance (standardized distance + cosine alignment)
 * - Pitch F0 range & center
 * - Spectral centroid & rolloff timbre
 * - Speaking rate & pause pattern
 */
class AcousticVoiceprintVerifier : SpeakerVerifier {
    override val engineName: String = "Kotlin MFCC + F0 + Prosody Voiceprint"
    override val isNeuralModelLoaded: Boolean = false

    override fun extractVoiceprint(pcm16: ShortArray, sampleRate: Int): VoiceprintProfile {
        return AcousticFeatureExtractor.extractVoiceprint(pcm16, sampleRate)
    }

    override fun compareVoiceprints(
        enrolled: VoiceprintProfile,
        probe: VoiceprintProfile
    ): SpeakerMatchResult {
        if (probe.voicedDurationSec < 0.35f || enrolled.mfccMean.isEmpty() || probe.mfccMean.isEmpty()) {
            return SpeakerMatchResult(
                similarityPercent = 50,
                mfccScore = 0.5f,
                pitchScore = 0.5f,
                spectralScore = 0.5f,
                prosodyScore = 0.5f,
                usedNeuralEmbedding = false
            )
        }

        // 1. MFCC comparison (skip C0 energy coefficient for gain invariance, focus on C1..C12)
        val dim = minOf(enrolled.mfccMean.size, probe.mfccMean.size)
        var mahalanobisSq = 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        var count = 0
        for (i in 1 until dim) {
            val a = enrolled.mfccMean[i].toDouble()
            val b = probe.mfccMean[i].toDouble()
            val varA = enrolled.mfccVariance.getOrElse(i) { 4f }.toDouble().coerceAtLeast(1.5)
            val varB = probe.mfccVariance.getOrElse(i) { 4f }.toDouble().coerceAtLeast(1.5)
            val pooledVar = (varA + varB) * 0.5 + 3.2
            val diff = a - b
            mahalanobisSq += (diff * diff) / pooledVar
            dot += a * b
            normA += a * a
            normB += b * b
            count++
        }
        val rmsMahal = if (count > 0) sqrt(mahalanobisSq / count) else 2.0
        val distScore = exp(-0.48 * rmsMahal).toFloat()
        val cosine = if (normA > 1e-6 && normB > 1e-6) {
            ((dot / sqrt(normA * normB)) + 1.0) * 0.5
        } else 0.5
        val mfccScore = (0.62f * distScore + 0.38f * cosine.toFloat()).coerceIn(0f, 1f)

        // 2. Pitch (F0) alignment
        val f0Diff = abs(enrolled.f0MeanHz - probe.f0MeanHz)
        val f0Scale = max(28f, enrolled.f0StdHz * 1.8f + 16f)
        val f0CenterScore = exp(-(f0Diff / f0Scale).toDouble()).toFloat()
        val overlapLow = max(enrolled.f0MinHz, probe.f0MinHz)
        val overlapHigh = minOf(enrolled.f0MaxHz, probe.f0MaxHz)
        val unionSpan = (max(enrolled.f0MaxHz, probe.f0MaxHz) - minOf(enrolled.f0MinHz, probe.f0MinHz)).coerceAtLeast(20f)
        val rangeOverlap = ((overlapHigh - overlapLow).coerceAtLeast(0f) / unionSpan).coerceIn(0f, 1f)
        val pitchScore = (0.65f * f0CenterScore + 0.35f * rangeOverlap).coerceIn(0f, 1f)

        // 3. Spectral timbre alignment
        val centDiff = abs(enrolled.spectralCentroidHz - probe.spectralCentroidHz) /
            max(450f, enrolled.spectralCentroidHz * 0.45f)
        val rollDiff = abs(enrolled.spectralRolloffHz - probe.spectralRolloffHz) /
            max(900f, enrolled.spectralRolloffHz * 0.45f)
        val spectralScore = exp(-0.65 * (0.55 * centDiff + 0.45 * rollDiff)).toFloat().coerceIn(0f, 1f)

        // 4. Prosody (speaking rate + pause pattern)
        val rateDiff = abs(enrolled.speakingRateSyllablesPerSec - probe.speakingRateSyllablesPerSec) / 2.6f
        val pauseDiff = abs(enrolled.pauseRatio - probe.pauseRatio) / 0.35f
        val prosodyScore = exp(-0.55 * (0.6 * rateDiff + 0.4 * pauseDiff)).toFloat().coerceIn(0f, 1f)

        val combined = (
            0.50f * mfccScore +
            0.28f * pitchScore +
            0.12f * spectralScore +
            0.10f * prosodyScore
        ).coerceIn(0.05f, 0.96f)

        return SpeakerMatchResult(
            similarityPercent = (combined * 100f).toInt().coerceIn(5, 96),
            mfccScore = mfccScore,
            pitchScore = pitchScore,
            spectralScore = spectralScore,
            prosodyScore = prosodyScore,
            usedNeuralEmbedding = false
        )
    }
}

/**
 * ONNX Runtime ECAPA-TDNN / 3D-Speaker embedding verifier.
 * Loads `assets/models/speaker_ecapa_tdnn.onnx` automatically if present.
 */
class OnnxSpeakerVerifier(
    private val context: Context,
    private val assetPath: String = DEFAULT_ASSET_PATH
) : SpeakerVerifier {

    companion object {
        private const val TAG = "OnnxSpeakerVerifier"
        const val DEFAULT_ASSET_PATH = "models/speaker_ecapa_tdnn.onnx"
    }

    private val acousticFallback = AcousticVoiceprintVerifier()
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    override var isNeuralModelLoaded: Boolean = false
        private set

    override val engineName: String
        get() = if (isNeuralModelLoaded) "ONNX ECAPA-TDNN ($assetPath)" else "ONNX Speaker Model (Not Found)"

    init {
        tryLoadModel()
    }

    private fun tryLoadModel() {
        try {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            if (bytes.isEmpty()) return
            val environment = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
            }
            env = environment
            session = environment.createSession(bytes, opts)
            isNeuralModelLoaded = true
            Log.i(TAG, "Loaded ONNX speaker verification model from assets/$assetPath")
        } catch (_: Exception) {
            isNeuralModelLoaded = false
        }
    }

    override fun extractVoiceprint(pcm16: ShortArray, sampleRate: Int): VoiceprintProfile {
        val base = acousticFallback.extractVoiceprint(pcm16, sampleRate)
        val activeSession = session ?: return base
        val activeEnv = env ?: return base

        return try {
            val inputName = activeSession.inputNames.firstOrNull() ?: return base
            val fbank = AcousticFeatureExtractor.extractLogMel80(pcm16, sampleRate)
            val frames = fbank.size
            val flat = FloatArray(frames * 80)
            for (t in 0 until frames) {
                System.arraycopy(fbank[t], 0, flat, t * 80, 80)
            }
            val tensor = OnnxTensor.createTensor(
                activeEnv,
                FloatBuffer.wrap(flat),
                longArrayOf(1L, frames.toLong(), 80L)
            )
            tensor.use { t ->
                activeSession.run(mapOf(inputName to t)).use { res ->
                    val emb = extractEmbedding(res[0].value)
                    if (emb != null && emb.isNotEmpty()) {
                        base.copy(neuralEmbedding = l2Normalize(emb).toList())
                    } else {
                        base
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "ONNX speaker embedding extraction failed, keeping acoustic features", e)
            base
        }
    }

    override fun compareVoiceprints(
        enrolled: VoiceprintProfile,
        probe: VoiceprintProfile
    ): SpeakerMatchResult {
        val acoustic = acousticFallback.compareVoiceprints(enrolled, probe)
        if (enrolled.neuralEmbedding.isNotEmpty() &&
            probe.neuralEmbedding.size == enrolled.neuralEmbedding.size
        ) {
            var dot = 0.0
            for (i in enrolled.neuralEmbedding.indices) {
                dot += enrolled.neuralEmbedding[i] * probe.neuralEmbedding[i]
            }
            // Cosine similarity [-1..1] calibrated for speaker verification (~0.25..0.85)
            val neuralScore = ((dot - 0.15) / 0.70).coerceIn(0.05, 0.96).toFloat()
            val blended = (0.78f * neuralScore + 0.22f * (acoustic.similarityPercent / 100f))
                .coerceIn(0.05f, 0.96f)
            return acoustic.copy(
                similarityPercent = (blended * 100f).toInt().coerceIn(5, 96),
                usedNeuralEmbedding = true
            )
        }
        return acoustic
    }

    private fun extractEmbedding(value: Any?): FloatArray? = when (value) {
        is FloatArray -> value
        is Array<*> -> (value.firstOrNull() as? FloatArray)
            ?: ((value.firstOrNull() as? Array<*>)?.firstOrNull() as? FloatArray)
        else -> null
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var sq = 0.0
        for (v in vec) sq += v * v
        val norm = sqrt(sq).coerceAtLeast(1e-8)
        return FloatArray(vec.size) { (vec[it] / norm).toFloat() }
    }

    override fun release() {
        try {
            session?.close()
        } catch (_: Exception) {
        }
        session = null
    }
}

class CompositeSpeakerVerifier(context: Context) : SpeakerVerifier {
    private val onnx = OnnxSpeakerVerifier(context)
    private val fallback = AcousticVoiceprintVerifier()

    override val isNeuralModelLoaded: Boolean
        get() = onnx.isNeuralModelLoaded

    override val engineName: String
        get() = if (onnx.isNeuralModelLoaded) onnx.engineName else fallback.engineName

    override fun extractVoiceprint(pcm16: ShortArray, sampleRate: Int): VoiceprintProfile {
        return if (onnx.isNeuralModelLoaded) {
            onnx.extractVoiceprint(pcm16, sampleRate)
        } else {
            fallback.extractVoiceprint(pcm16, sampleRate)
        }
    }

    override fun compareVoiceprints(
        enrolled: VoiceprintProfile,
        probe: VoiceprintProfile
    ): SpeakerMatchResult {
        return if (onnx.isNeuralModelLoaded) {
            onnx.compareVoiceprints(enrolled, probe)
        } else {
            fallback.compareVoiceprints(enrolled, probe)
        }
    }

    override fun release() {
        onnx.release()
    }
}
