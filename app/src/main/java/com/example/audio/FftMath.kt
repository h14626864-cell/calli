package com.example.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin DSP math helpers: Radix-2 Cooley-Tukey FFT/IFFT, Hann window, and Mel filterbanks.
 */
object FftMath {

    fun hannWindow(size: Int): FloatArray {
        return FloatArray(size) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (size - 1)))).toFloat()
        }
    }

    /**
     * In-place Radix-2 FFT. [real] and [imag] must have the same power-of-two length.
     */
    fun fft(real: FloatArray, imag: FloatArray, inverse: Boolean = false) {
        val n = real.size
        if (n <= 1) return

        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        val sign = if (inverse) 1.0 else -1.0
        var len = 2
        while (len <= n) {
            val angle = sign * 2.0 * PI / len
            val wLenR = cos(angle).toFloat()
            val wLenI = sin(angle).toFloat()
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }

        if (inverse) {
            val invN = 1f / n
            for (i in 0 until n) {
                real[i] *= invN
                imag[i] *= invN
            }
        }
    }

    fun hzToMel(hz: Double): Double = 2595.0 * kotlin.math.log10(1.0 + hz / 700.0)

    fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    /**
     * Builds triangular Mel filterbank weights of shape [numFilters][fftSize / 2 + 1].
     */
    fun buildMelFilterbank(
        numFilters: Int,
        fftSize: Int,
        sampleRate: Int,
        minHz: Double = 80.0,
        maxHz: Double = (sampleRate / 2.0) - 200.0
    ): Array<FloatArray> {
        val bins = fftSize / 2 + 1
        val lowMel = hzToMel(minHz)
        val highMel = hzToMel(maxHz.coerceAtMost(sampleRate / 2.0))
        val melPoints = DoubleArray(numFilters + 2) { i ->
            lowMel + (highMel - lowMel) * i / (numFilters + 1)
        }
        val binPoints = IntArray(numFilters + 2) { i ->
            val hz = melToHz(melPoints[i])
            ((fftSize + 1) * hz / sampleRate).toInt().coerceIn(0, bins - 1)
        }

        val bank = Array(numFilters) { FloatArray(bins) }
        for (m in 1..numFilters) {
            val left = binPoints[m - 1]
            val center = binPoints[m].coerceAtLeast(left + 1)
            val right = binPoints[m + 1].coerceAtLeast(center + 1).coerceAtMost(bins - 1)
            for (k in left until center) {
                bank[m - 1][k] = (k - left).toFloat() / (center - left).coerceAtLeast(1)
            }
            for (k in center..right) {
                bank[m - 1][k] = (right - k).toFloat() / (right - center).coerceAtLeast(1)
            }
        }
        return bank
    }

    fun computeRmsDb(pcm16: ShortArray): Float {
        if (pcm16.isEmpty()) return -90f
        var sumSq = 0.0
        for (s in pcm16) {
            val norm = s / 32768.0
            sumSq += norm * norm
        }
        val rms = sqrt(sumSq / pcm16.size)
        return if (rms < 1e-6) -90f else (20.0 * kotlin.math.log10(rms)).toFloat()
    }

    fun dctType2(input: FloatArray, outputCount: Int): FloatArray {
        val n = input.size
        val out = FloatArray(outputCount)
        val factor = PI / n
        for (k in 0 until outputCount) {
            var sum = 0.0
            for (i in 0 until n) {
                sum += input[i] * cos(factor * (i + 0.5) * k)
            }
            out[k] = sum.toFloat()
        }
        return out
    }
}
