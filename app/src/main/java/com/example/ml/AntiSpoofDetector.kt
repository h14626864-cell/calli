package com.example.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.audio.FftMath
import com.example.model.RiskLevel
import com.example.model.SensitivityLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.exp

/**
 * Single configuration object holding the AASIST-L anti-spoofing ONNX model contract:
 * - model file name / asset path
 * - input window size (64,600 samples @ 16 kHz mono, float32 in [-1, 1], no normalization)
 * - rolling average window (6 chunks = 30 seconds)
 * - user-calibrated threshold (null until calibrated in Test Lab)
 */
object AntiSpoofConfig {
    const val MODEL_FILE_NAME = "antispoof.onnx"
    const val MODEL_ASSET_PATH = "models/antispoof.onnx"
    const val INPUT_TENSOR_NAME = "wave"
    const val OUTPUT_TENSOR_NAME = "logits"

    const val SAMPLE_RATE = 16000
    const val WINDOW_SAMPLES = 64600 // ~4.0375s @ 16kHz
    const val ROLLING_WINDOW_CHUNKS = 6 // 5-6 chunks = 25-30s rolling window
    const val MIN_CLIPS_PER_CLASS_TO_TRUST = 30

    // Raw audio quality gate constants
    const val MIN_USABLE_SAMPLES = 8000 // at least 0.5s
    const val MIN_USABLE_RMS_DB = -52.0f
    const val CLIPPING_SAMPLE_ABS = 32600
    const val MAX_CLIPPING_RATIO = 0.035f
    const val MIN_USABLE_SNR_DB = 3.0f

    // Sigmoid slope around user-calibrated threshold
    const val DEFAULT_SIGMOID_SLOPE = 1.15f

    // Active threshold set by the user in Test Lab (null = uncalibrated)
    @Volatile
    var calibratedThreshold: Float? = null

    /**
     * Extracts a [windowSize] (64,600) float32 waveform in [-1, 1] with NO normalization:
     * - If [rawPcm16] has >= [windowSize] samples (e.g. a 5s chunk of 80,000 samples),
     *   takes the most recent [windowSize] samples.
     * - If [rawPcm16] has < [windowSize] samples (short-chunk handling), repeats/tiles
     *   the samples to fill [windowSize], matching `eval_detector.py`.
     */
    fun extractWaveWindow(
        rawPcm16: ShortArray,
        windowSize: Int = WINDOW_SAMPLES
    ): FloatArray {
        val out = FloatArray(windowSize)
        if (rawPcm16.isEmpty()) return out

        if (rawPcm16.size >= windowSize) {
            val start = rawPcm16.size - windowSize
            for (i in 0 until windowSize) {
                out[i] = (rawPcm16[start + i] / 32768.0f).coerceIn(-1.0f, 1.0f)
            }
        } else {
            val len = rawPcm16.size
            for (i in 0 until windowSize) {
                out[i] = (rawPcm16[i % len] / 32768.0f).coerceIn(-1.0f, 1.0f)
            }
        }
        return out
    }

    /**
     * Splits a longer recording (e.g. 10-20s Test Lab clip) into non-overlapping 64,600-sample
     * windows (or tiles short clips), identical to `windows(wav)` in `eval_detector.py`.
     */
    fun extractNonOverlappingWindows(
        rawPcm16: ShortArray,
        windowSize: Int = WINDOW_SAMPLES
    ): List<FloatArray> {
        if (rawPcm16.isEmpty()) return listOf(FloatArray(windowSize))
        if (rawPcm16.size < windowSize) {
            return listOf(extractWaveWindow(rawPcm16, windowSize))
        }
        val windows = mutableListOf<FloatArray>()
        var i = 0
        while (i + windowSize <= rawPcm16.size) {
            val w = FloatArray(windowSize)
            for (j in 0 until windowSize) {
                w[j] = (rawPcm16[i + j] / 32768.0f).coerceIn(-1.0f, 1.0f)
            }
            windows.add(w)
            i += windowSize
        }
        return if (windows.isNotEmpty()) windows else listOf(extractWaveWindow(rawPcm16, windowSize))
    }

    /**
     * Evaluates whether raw chunk audio passes the quality gate (not clipping, not too quiet,
     * and acceptable SNR).
     */
    fun evaluateQualityGate(
        rawPcm16: ShortArray,
        snrEstimateDb: Float? = null
    ): AudioQualityGateResult {
        if (rawPcm16.size < MIN_USABLE_SAMPLES) {
            return AudioQualityGateResult(
                isUsable = false,
                rejectReason = QualityRejectReason.TOO_SHORT,
                rmsDb = -90f,
                peakRatio = 0f,
                clippingRatio = 0f,
                snrDb = snrEstimateDb ?: 0f
            )
        }

        val rmsDb = FftMath.computeRmsDb(rawPcm16)
        var clippedCount = 0
        var maxAbs = 0
        for (s in rawPcm16) {
            val a = abs(s.toInt())
            if (a > maxAbs) maxAbs = a
            if (a >= CLIPPING_SAMPLE_ABS) clippedCount++
        }
        val peakRatio = (maxAbs / 32768.0f).coerceIn(0f, 1f)
        val clippingRatio = clippedCount.toFloat() / rawPcm16.size.toFloat()
        val effectiveSnr = snrEstimateDb ?: estimateRawSnrDb(rawPcm16)

        val reason = when {
            rmsDb < MIN_USABLE_RMS_DB -> QualityRejectReason.TOO_QUIET
            clippingRatio > MAX_CLIPPING_RATIO -> QualityRejectReason.CLIPPING
            effectiveSnr < MIN_USABLE_SNR_DB -> QualityRejectReason.LOW_SNR
            else -> null
        }

        return AudioQualityGateResult(
            isUsable = reason == null,
            rejectReason = reason,
            rmsDb = rmsDb,
            peakRatio = peakRatio,
            clippingRatio = clippingRatio,
            snrDb = effectiveSnr
        )
    }

    private fun estimateRawSnrDb(pcm16: ShortArray): Float {
        val frameSize = 400 // 25ms @ 16kHz
        if (pcm16.size < frameSize * 2) return 12f
        val energies = mutableListOf<Float>()
        var i = 0
        while (i + frameSize <= pcm16.size) {
            var sum = 0.0
            for (j in 0 until frameSize) {
                val n = pcm16[i + j] / 32768.0
                sum += n * n
            }
            val rms = kotlin.math.sqrt(sum / frameSize).coerceAtLeast(1e-6)
            energies.add((20.0 * kotlin.math.log10(rms)).toFloat())
            i += frameSize
        }
        if (energies.isEmpty()) return 12f
        energies.sort()
        val noiseFloor = energies[(energies.size * 0.15).toInt().coerceIn(0, energies.lastIndex)]
        val signalPeak = energies[(energies.size * 0.85).toInt().coerceIn(0, energies.lastIndex)]
        return (signalPeak - noiseFloor).coerceIn(0f, 40f)
    }

    /**
     * Converts a raw detector score (`logits[1] - logits[0]`, higher = more human) into a
     * spoof indicator in [0, 1] using a sigmoid centered around [threshold]:
     * - score < threshold => spoofIndicator > 0.5 (more AI-like)
     * - score > threshold => spoofIndicator < 0.5 (more human-like)
     */
    fun scoreToSpoofIndicator(
        score: Float,
        threshold: Float,
        slope: Float = DEFAULT_SIGMOID_SLOPE
    ): Float {
        val exponent = (slope * (score - threshold)).toDouble().coerceIn(-20.0, 20.0)
        return (1.0 / (1.0 + exp(exponent))).toFloat().coerceIn(0.01f, 0.99f)
    }

    /**
     * Enforces the strict calibration & verdict rule:
     * 1. When [calibratedThreshold] is null (uncalibrated), [detectorRollingScore] MUST NOT
     *    change [baseSyntheticIndicator] or the final [RiskLevel] verdict.
     * 2. When [calibratedThreshold] is set and [detectorRollingScore] is non-null, converts
     *    the score to a spoof indicator via sigmoid around [calibratedThreshold] and blends it
     *    into the synthetic indicator as ONE signal among others.
     * 3. The detector / synthetic indicator may raise the verdict to [RiskLevel.SUSPICIOUS],
     *    but NEVER to [RiskLevel.DANGER] by itself ([RiskLevel.DANGER] requires a scam cue
     *    plus another signal).
     */
    fun fuseVerdictWithCalibrationRule(
        baseSyntheticIndicator: Float,
        effectiveScamIndicator: Float,
        speakerSimilarityPercent: Int?,
        detectorRollingScore: Float?,
        calibratedThreshold: Float?,
        sensitivity: SensitivityLevel = SensitivityLevel.BALANCED,
        aiUnavailable: Boolean = false
    ): CalibratedVerdictFusion {
        val isCalibrated = calibratedThreshold != null
        val detectorSpoofIndicator: Float? = if (isCalibrated && detectorRollingScore != null) {
            scoreToSpoofIndicator(detectorRollingScore, calibratedThreshold!!)
        } else {
            null
        }

        // Uncalibrated detector NEVER changes the synthetic indicator
        val combinedSynthetic = if (detectorSpoofIndicator != null) {
            (0.65f * baseSyntheticIndicator + 0.35f * detectorSpoofIndicator).coerceIn(0f, 0.95f)
        } else {
            baseSyntheticIndicator.coerceIn(0f, 0.95f)
        }

        val speakerRisk = if (speakerSimilarityPercent != null) {
            ((100f - speakerSimilarityPercent) / 100f).coerceIn(0f, 0.95f)
        } else null

        val fusedRisk = if (speakerRisk != null) {
            if (aiUnavailable) {
                (0.70f * speakerRisk + 0.30f * combinedSynthetic).coerceIn(0f, 0.95f)
            } else {
                (0.34f * speakerRisk + 0.33f * combinedSynthetic + 0.33f * effectiveScamIndicator).coerceIn(0f, 0.95f)
            }
        } else {
            (0.52f * combinedSynthetic + 0.48f * effectiveScamIndicator).coerceIn(0f, 0.95f)
        }

        val (suspiciousThreshold, dangerThreshold) = when (sensitivity) {
            SensitivityLevel.LOW -> 0.52f to 0.76f
            SensitivityLevel.BALANCED -> 0.40f to 0.65f
            SensitivityLevel.HIGH -> 0.30f to 0.54f
        }

        // DANGER strictly requires a scam cue plus another signal (synthetic indicator, speaker mismatch, or high fused risk).
        // The anti-spoof detector or synthetic indicator alone can raise the level to SUSPICIOUS, never DANGER by itself.
        val hasScamCue = effectiveScamIndicator >= 0.42f
        val hasSecondSignal = combinedSynthetic >= 0.42f ||
            (speakerSimilarityPercent != null && speakerSimilarityPercent < 55) ||
            effectiveScamIndicator >= 0.75f

        val canReachDanger = hasScamCue && hasSecondSignal &&
            (fusedRisk >= dangerThreshold || effectiveScamIndicator >= 0.75f)

        val verdict = when {
            canReachDanger -> RiskLevel.DANGER
            fusedRisk >= suspiciousThreshold ||
                effectiveScamIndicator >= 0.46f ||
                combinedSynthetic >= 0.54f ||
                (detectorSpoofIndicator != null && detectorSpoofIndicator >= 0.62f) ||
                (speakerSimilarityPercent != null && speakerSimilarityPercent < 44) -> RiskLevel.SUSPICIOUS
            else -> RiskLevel.SAFE
        }

        return CalibratedVerdictFusion(
            verdict = verdict,
            fusedRiskScore = fusedRisk,
            combinedSyntheticIndicator = combinedSynthetic,
            detectorSpoofIndicator = detectorSpoofIndicator,
            isDetectorCalibrated = isCalibrated
        )
    }
}

enum class QualityRejectReason {
    TOO_SHORT,
    TOO_QUIET,
    CLIPPING,
    LOW_SNR
}

data class AudioQualityGateResult(
    val isUsable: Boolean,
    val rejectReason: QualityRejectReason?,
    val rmsDb: Float,
    val peakRatio: Float,
    val clippingRatio: Float,
    val snrDb: Float
)

data class AntiSpoofChunkResult(
    val score: Float?, // logits[1] - logits[0]; higher = more human; null if skipped or model not loaded
    val spoofLogit: Float? = null,
    val humanLogit: Float? = null,
    val qualityGate: AudioQualityGateResult,
    val modelLoaded: Boolean
)

data class CalibratedVerdictFusion(
    val verdict: RiskLevel,
    val fusedRiskScore: Float,
    val combinedSyntheticIndicator: Float,
    val detectorSpoofIndicator: Float?,
    val isDetectorCalibrated: Boolean
)

/**
 * Rolling window aggregator for the last 5-6 chunk scores (25-30 seconds).
 */
class AntiSpoofRollingTracker(
    private val maxChunks: Int = AntiSpoofConfig.ROLLING_WINDOW_CHUNKS
) {
    private val scores = ArrayDeque<Float>()

    @Synchronized
    fun addScore(score: Float?) {
        if (score == null || score.isNaN() || score.isInfinite()) return
        if (scores.size >= maxChunks) {
            scores.removeFirst()
        }
        scores.addLast(score)
    }

    @Synchronized
    fun averageScore(): Float? {
        if (scores.isEmpty()) return null
        return scores.average().toFloat()
    }

    @Synchronized
    fun count(): Int = scores.size

    @Synchronized
    fun clear() {
        scores.clear()
    }
}

/**
 * Swappable interface for the AASIST-L anti-spoofing ONNX detector.
 */
interface AntiSpoofDetector {
    val engineName: String
    val isModelLoaded: Boolean
    val loadDiagnosticMessage: String
    suspend fun analyzeRawChunk(rawPcm16: ShortArray, snrEstimateDb: Float? = null): AntiSpoofChunkResult
    suspend fun scoreFullClip(rawPcm16: ShortArray): Float?
    fun importExternalModel(uri: Uri): Boolean
    fun release() {}
}

/**
 * ONNX Runtime AASIST-L anti-spoofing detector following the [OnnxSpeakerVerifier] pattern:
 * - Loads `assets/models/antispoof.onnx` (or user-imported `filesDir/models/antispoof.onnx`) if present.
 * - If missing or failing, returns null scores and keeps current behavior without crashing.
 * - Runs inference off the main thread (`Dispatchers.Default`) with 2 intra-op threads.
 */
class OnnxAntiSpoofDetector(
    private val context: Context,
    private val assetPath: String = AntiSpoofConfig.MODEL_ASSET_PATH
) : AntiSpoofDetector {

    companion object {
        private const val TAG = "OnnxAntiSpoofDetector"
    }

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    override var isModelLoaded: Boolean = false
        private set

    override var loadDiagnosticMessage: String = "Not initialized"
        private set

    override val engineName: String
        get() = if (isModelLoaded) {
            "ONNX AASIST-L (${AntiSpoofConfig.MODEL_FILE_NAME})"
        } else {
            "ONNX AASIST-L (Not Found — $assetPath)"
        }

    init {
        tryLoadModel()
    }

    @Synchronized
    fun tryLoadModel() {
        try {
            session?.close()
        } catch (_: Exception) {
        }
        session = null
        isModelLoaded = false

        val importedFile = File(File(context.filesDir, "models"), AntiSpoofConfig.MODEL_FILE_NAME)
        val modelBytes: ByteArray? = try {
            if (importedFile.exists() && importedFile.length() > 1024L) {
                importedFile.readBytes()
            } else {
                readBundledModel()
            }
        } catch (e: Exception) {
            loadDiagnosticMessage = "Model file not found at assets/$assetPath"
            null
        }

        if (modelBytes == null || modelBytes.isEmpty()) {
            isModelLoaded = false
            return
        }

        try {
            val environment = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
            }
            val ortSession = environment.createSession(modelBytes, opts)
            env = environment
            session = ortSession
            isModelLoaded = true
            loadDiagnosticMessage = "Loaded (${modelBytes.size / 1024} KB)"
            Log.i(TAG, "Loaded AASIST-L anti-spoofing ONNX model ($loadDiagnosticMessage)")
        } catch (e: Exception) {
            isModelLoaded = false
            loadDiagnosticMessage = "ONNX load error: ${e.message ?: e.javaClass.simpleName}"
            Log.w(TAG, "Failed to load AASIST-L ONNX model", e)
        }
    }

    /**
     * Reads the anti-spoof model shipped inside the APK. The exact asset name is tried first,
     * then any other .onnx file under models/, so the detector still loads if the bundled file
     * is renamed.
     */
    private fun readBundledModel(): ByteArray? {
        val direct = try {
            context.assets.open(assetPath).use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
        if (direct != null && direct.isNotEmpty()) return direct
        val names = try {
            context.assets.list("models").orEmpty()
        } catch (e: Exception) {
            emptyArray<String>()
        }
        for (name in names) {
            if (!name.endsWith(".onnx", ignoreCase = true)) continue
            val bytes = try {
                context.assets.open("models/$name").use { it.readBytes() }
            } catch (e: Exception) {
                null
            }
            if (bytes != null && bytes.isNotEmpty()) {
                Log.i(TAG, "Using bundled anti-spoof model models/$name")
                return bytes
            }
        }
        return null
    }

    override fun importExternalModel(uri: Uri): Boolean {
        return try {
            val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
            val destFile = File(modelsDir, AntiSpoofConfig.MODEL_FILE_NAME)
            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            tryLoadModel()
            isModelLoaded
        } catch (e: Exception) {
            loadDiagnosticMessage = "Import failed: ${e.message}"
            Log.e(TAG, "Failed importing external antispoof.onnx", e)
            false
        }
    }

    override suspend fun analyzeRawChunk(
        rawPcm16: ShortArray,
        snrEstimateDb: Float?
    ): AntiSpoofChunkResult = withContext(Dispatchers.Default) {
        val gate = AntiSpoofConfig.evaluateQualityGate(rawPcm16, snrEstimateDb)
        if (!gate.isUsable || !isModelLoaded) {
            return@withContext AntiSpoofChunkResult(
                score = null,
                qualityGate = gate,
                modelLoaded = isModelLoaded
            )
        }

        val wave = AntiSpoofConfig.extractWaveWindow(rawPcm16, AntiSpoofConfig.WINDOW_SAMPLES)
        val logits = runSingleWindowInference(wave)
            ?: return@withContext AntiSpoofChunkResult(
                score = null,
                qualityGate = gate,
                modelLoaded = isModelLoaded
            )

        val spoofLogit = logits[0]
        val humanLogit = logits[1]
        val score = humanLogit - spoofLogit // higher = more human

        AntiSpoofChunkResult(
            score = score,
            spoofLogit = spoofLogit,
            humanLogit = humanLogit,
            qualityGate = gate,
            modelLoaded = true
        )
    }

    override suspend fun scoreFullClip(rawPcm16: ShortArray): Float? = withContext(Dispatchers.Default) {
        if (!isModelLoaded || rawPcm16.isEmpty()) return@withContext null
        val windows = AntiSpoofConfig.extractNonOverlappingWindows(rawPcm16, AntiSpoofConfig.WINDOW_SAMPLES)
        val scores = mutableListOf<Float>()
        for (w in windows) {
            val logits = runSingleWindowInference(w) ?: continue
            scores.add(logits[1] - logits[0])
        }
        if (scores.isEmpty()) null else scores.average().toFloat()
    }

    @Synchronized
    private fun runSingleWindowInference(wave64600: FloatArray): FloatArray? {
        val activeSession = session ?: return null
        val activeEnv = env ?: return null

        return try {
            val inputName = if (activeSession.inputNames.contains(AntiSpoofConfig.INPUT_TENSOR_NAME)) {
                AntiSpoofConfig.INPUT_TENSOR_NAME
            } else {
                activeSession.inputNames.firstOrNull() ?: return null
            }

            val tensor = OnnxTensor.createTensor(
                activeEnv,
                FloatBuffer.wrap(wave64600),
                longArrayOf(1L, wave64600.size.toLong())
            )
            tensor.use { t ->
                activeSession.run(mapOf(inputName to t)).use { result ->
                    extractLogitsPair(result[0].value)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "ONNX anti-spoof inference failed", e)
            null
        }
    }

    private fun extractLogitsPair(value: Any?): FloatArray? {
        return when (value) {
            is FloatArray -> if (value.size >= 2) floatArrayOf(value[0], value[1]) else null
            is Array<*> -> {
                val first = value.firstOrNull()
                if (first is FloatArray && first.size >= 2) {
                    floatArrayOf(first[0], first[1])
                } else null
            }
            else -> null
        }
    }

    override fun release() {
        try {
            session?.close()
        } catch (_: Exception) {
        }
        session = null
    }
}
