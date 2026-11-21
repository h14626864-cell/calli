package com.example.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import com.example.audio.FftMath
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Swappable speech denoising interface.
 * Implement with ONNX (RNNoise / DeepFilterNet / GTCRN) or pure-Kotlin spectral gating fallback.
 */
interface AudioDenoiser {
    val engineName: String
    val isNeuralModelLoaded: Boolean
    fun denoise(pcm16: ShortArray, sampleRate: Int = 16000): ShortArray
    fun release() {}
}

/**
 * Pure Kotlin STFT spectral gating / Wiener-like noise suppression fallback.
 * Combines DC high-pass filtering with 512-pt Hann overlap-add spectral noise floor subtraction.
 */
class KotlinSpectralDenoiser : AudioDenoiser {
    override val engineName: String = "Kotlin Spectral Gating + Hardware NS"
    override val isNeuralModelLoaded: Boolean = false

    override fun denoise(pcm16: ShortArray, sampleRate: Int): ShortArray {
        val fftSize = 512
        val hop = fftSize / 2
        if (pcm16.size < fftSize) return pcm16.copyOf()

        // Step 1: 1st-order high-pass filter (~80Hz) to remove rumble / DC bias
        val input = FloatArray(pcm16.size)
        var prevIn = 0f
        var prevOut = 0f
        val alpha = 0.968f
        for (i in pcm16.indices) {
            val x = pcm16[i] / 32768f
            val y = alpha * (prevOut + x - prevIn)
            prevIn = x
            prevOut = y
            input[i] = y
        }

        val window = FftMath.hannWindow(fftSize)
        val numFrames = ((input.size - fftSize) / hop) + 1
        val bins = fftSize / 2 + 1

        // Step 2: Estimate per-bin noise magnitude floor from the quietest 20% frames
        val frameMags = Array(numFrames) { FloatArray(bins) }
        val frameRms = FloatArray(numFrames)
        val real = FloatArray(fftSize)
        val imag = FloatArray(fftSize)

        for (f in 0 until numFrames) {
            val offset = f * hop
            var sq = 0f
            for (i in 0 until fftSize) {
                val s = input[offset + i] * window[i]
                real[i] = s
                imag[i] = 0f
                sq += s * s
            }
            frameRms[f] = sqrt(sq / fftSize)
            FftMath.fft(real, imag, inverse = false)
            for (k in 0 until bins) {
                frameMags[f][k] = sqrt(real[k] * real[k] + imag[k] * imag[k])
            }
        }

        val quietCount = max(1, (numFrames * 0.20f).toInt())
        val quietIndices = frameRms.indices.sortedBy { frameRms[it] }.take(quietCount)
        val noiseMag = FloatArray(bins)
        for (idx in quietIndices) {
            val mags = frameMags[idx]
            for (k in 0 until bins) {
                noiseMag[k] += mags[k]
            }
        }
        for (k in 0 until bins) {
            noiseMag[k] /= quietCount
        }

        // Step 3: Soft spectral gating with Wiener gain and overlap-add synthesis
        val output = FloatArray(input.size)
        val normAcc = FloatArray(input.size)
        val overSubtraction = 1.35f
        val spectralFloor = 0.09f

        for (f in 0 until numFrames) {
            val offset = f * hop
            for (i in 0 until fftSize) {
                real[i] = input[offset + i] * window[i]
                imag[i] = 0f
            }
            FftMath.fft(real, imag, inverse = false)

            for (k in 0 until bins) {
                val mag = sqrt(real[k] * real[k] + imag[k] * imag[k]).coerceAtLeast(1e-7f)
                val noise = noiseMag[k] * overSubtraction
                val snrPost = (mag * mag) / (noise * noise + 1e-9f)
                val gain = ((snrPost - 1f) / (snrPost + 0.5f)).coerceIn(spectralFloor, 1f)

                real[k] *= gain
                imag[k] *= gain
                if (k in 1 until bins - 1) {
                    val mirror = fftSize - k
                    real[mirror] *= gain
                    imag[mirror] *= gain
                }
            }

            FftMath.fft(real, imag, inverse = true)
            for (i in 0 until fftSize) {
                val idx = offset + i
                if (idx < output.size) {
                    output[idx] += real[i] * window[i]
                    normAcc[idx] += window[i] * window[i]
                }
            }
        }

        return ShortArray(input.size) { i ->
            val v = if (normAcc[i] > 1e-4f) output[i] / normAcc[i] else input[i]
            (v.coerceIn(-0.99f, 0.99f) * 32767f).toInt().toShort()
        }
    }
}

/**
 * ONNX Runtime speech denoiser that automatically loads `assets/models/denoiser_rnnoise.onnx`
 * when present, or reports unavailable so [CompositeAudioDenoiser] uses [KotlinSpectralDenoiser].
 */
class OnnxAudioDenoiser(
    private val context: Context,
    private val assetPath: String = DEFAULT_ASSET_PATH
) : AudioDenoiser {

    companion object {
        private const val TAG = "OnnxAudioDenoiser"
        const val DEFAULT_ASSET_PATH = "models/denoiser_rnnoise.onnx"
    }

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    override var isNeuralModelLoaded: Boolean = false
        private set

    override val engineName: String
        get() = if (isNeuralModelLoaded) "ONNX Neural Denoiser ($assetPath)" else "ONNX Denoiser (Model Not Found)"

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
            Log.i(TAG, "Loaded ONNX denoiser model from assets/$assetPath")
        } catch (_: Exception) {
            isNeuralModelLoaded = false
        }
    }

    override fun denoise(pcm16: ShortArray, sampleRate: Int): ShortArray {
        val activeSession = session ?: return pcm16
        val activeEnv = env ?: return pcm16
        return try {
            val inputName = activeSession.inputNames.firstOrNull() ?: return pcm16
            val floats = FloatArray(pcm16.size) { pcm16[it] / 32768f }
            val tensor = OnnxTensor.createTensor(
                activeEnv,
                FloatBuffer.wrap(floats),
                longArrayOf(1L, floats.size.toLong())
            )
            tensor.use { t ->
                activeSession.run(mapOf(inputName to t)).use { results ->
                    val raw = results[0].value
                    val outFloats = extractFloatArray(raw) ?: return pcm16
                    val outLen = min(outFloats.size, pcm16.size)
                    ShortArray(pcm16.size) { idx ->
                        val v = if (idx < outLen) outFloats[idx] else floats[idx]
                        (v.coerceIn(-0.99f, 0.99f) * 32767f).toInt().toShort()
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "ONNX denoiser inference failed, returning input for fallback", e)
            pcm16
        }
    }

    private fun extractFloatArray(value: Any?): FloatArray? = when (value) {
        is FloatArray -> value
        is Array<*> -> (value.firstOrNull() as? FloatArray)
            ?: ((value.firstOrNull() as? Array<*>)?.firstOrNull() as? FloatArray)
        else -> null
    }

    override fun release() {
        try {
            session?.close()
        } catch (_: Exception) {
        }
        session = null
    }
}

/**
 * Selects ONNX neural denoiser when the asset model is installed, otherwise seamlessly uses
 * pure Kotlin STFT spectral gating.
 */
class CompositeAudioDenoiser(context: Context) : AudioDenoiser {
    private val onnx = OnnxAudioDenoiser(context)
    private val fallback = KotlinSpectralDenoiser()

    override val isNeuralModelLoaded: Boolean
        get() = onnx.isNeuralModelLoaded

    override val engineName: String
        get() = if (onnx.isNeuralModelLoaded) onnx.engineName else fallback.engineName

    override fun denoise(pcm16: ShortArray, sampleRate: Int): ShortArray {
        return if (onnx.isNeuralModelLoaded) {
            onnx.denoise(pcm16, sampleRate)
        } else {
            fallback.denoise(pcm16, sampleRate)
        }
    }

    override fun release() {
        onnx.release()
    }
}
