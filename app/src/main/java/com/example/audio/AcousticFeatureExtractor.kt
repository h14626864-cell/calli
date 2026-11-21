package com.example.audio

import com.example.model.VoiceprintProfile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Extracts local acoustic voiceprint descriptors in pure Kotlin:
 * - 13 MFCC mean & variance
 * - Pitch (F0) mean, min, max, std via normalized autocorrelation
 * - Spectral centroid, rolloff (85%), flatness, zero-crossing rate
 * - Speaking rate (syllable-nucleus onset peaks/sec) & pause ratio / average pause duration
 * - Also provides 80-bin Log-Mel filterbank frames for optional ONNX ECAPA-TDNN models
 */
object AcousticFeatureExtractor {

    private const val FFT_SIZE = 512
    private const val NUM_MEL_FILTERS = 26
    private const val NUM_MFCC = 13

    fun extractVoiceprint(pcm16: ShortArray, sampleRate: Int = 16000): VoiceprintProfile {
        if (pcm16.size < FFT_SIZE) {
            return emptyProfile(FftMath.computeRmsDb(pcm16))
        }

        val frameLen = (sampleRate * 0.025).toInt().coerceAtMost(FFT_SIZE) // 25ms = 400 @ 16kHz
        val hopLen = (sampleRate * 0.010).toInt().coerceAtLeast(80)        // 10ms = 160 @ 16kHz
        val window = FftMath.hannWindow(frameLen)
        // Telephony-band Mel filterbank (200Hz..3800Hz) keeps close-mic enrollment compatible with speakerphone calls
        val melBank = FftMath.buildMelFilterbank(
            numFilters = NUM_MEL_FILTERS,
            fftSize = FFT_SIZE,
            sampleRate = sampleRate,
            minHz = 200.0,
            maxHz = min(3800.0, sampleRate / 2.0 - 200.0)
        )
        val numFrames = ((pcm16.size - frameLen) / hopLen).coerceAtLeast(1)

        // Normalize PCM with light pre-emphasis (0.97)
        val norm = FloatArray(pcm16.size) { pcm16[it] / 32768f }
        val preEmph = FloatArray(pcm16.size)
        preEmph[0] = norm[0]
        for (i in 1 until norm.size) {
            preEmph[i] = norm[i] - 0.97f * norm[i - 1]
        }

        // First pass: frame RMS energies for adaptive VAD and SNR estimate
        val frameEnergies = FloatArray(numFrames)
        for (f in 0 until numFrames) {
            val start = f * hopLen
            var sq = 0f
            for (i in 0 until frameLen) {
                val s = norm[start + i]
                sq += s * s
            }
            frameEnergies[f] = sqrt(sq / frameLen)
        }

        val sortedEnergies = frameEnergies.sorted()
        val noiseFloor = sortedEnergies[(sortedEnergies.size * 0.15f).toInt().coerceIn(0, sortedEnergies.lastIndex)]
            .coerceAtLeast(1e-5f)
        val speechRef = sortedEnergies[(sortedEnergies.size * 0.85f).toInt().coerceIn(0, sortedEnergies.lastIndex)]
            .coerceAtLeast(noiseFloor * 1.1f)
        val vadThreshold = max(noiseFloor * 2.4f, speechRef * 0.18f).coerceAtLeast(0.008f)
        val snrEstimateDb = (20.0 * log10((speechRef / noiseFloor).toDouble())).toFloat().coerceIn(0f, 45f)

        val mfccFrames = ArrayList<FloatArray>(numFrames)
        val f0Values = ArrayList<Float>(numFrames)
        val voicedEnergies = ArrayList<Float>(numFrames)
        var centroidSum = 0.0
        var rolloffSum = 0.0
        var flatnessSum = 0.0
        var zcrSum = 0.0
        var voicedFrameCount = 0

        val isVoicedFlags = BooleanArray(numFrames)
        val real = FloatArray(FFT_SIZE)
        val imag = FloatArray(FFT_SIZE)
        val power = FloatArray(FFT_SIZE / 2 + 1)
        val binHz = sampleRate.toDouble() / FFT_SIZE

        for (f in 0 until numFrames) {
            val start = f * hopLen
            val voiced = frameEnergies[f] >= vadThreshold
            isVoicedFlags[f] = voiced
            if (!voiced) continue

            voicedFrameCount++
            voicedEnergies.add(frameEnergies[f])

            // Zero-crossing rate on raw normalized frame
            var zc = 0
            for (i in 1 until frameLen) {
                if ((norm[start + i] >= 0f) != (norm[start + i - 1] >= 0f)) zc++
            }
            zcrSum += zc.toDouble() / frameLen

            // FFT on windowed pre-emphasized frame
            real.fill(0f)
            imag.fill(0f)
            for (i in 0 until frameLen) {
                real[i] = preEmph[start + i] * window[i]
            }
            FftMath.fft(real, imag, inverse = false)

            var totalPower = 1e-12
            var weightedFreq = 0.0
            var logPowerSum = 0.0
            val bins = power.size
            for (k in 0 until bins) {
                val p = real[k] * real[k] + imag[k] * imag[k]
                power[k] = p
                totalPower += p
                weightedFreq += k * binHz * p
                logPowerSum += ln((p + 1e-12).toDouble())
            }

            centroidSum += weightedFreq / totalPower

            // Spectral rolloff (85% energy)
            val rolloffTarget = totalPower * 0.85
            var acc = 0.0
            var rolloffBin = bins - 1
            for (k in 0 until bins) {
                acc += power[k]
                if (acc >= rolloffTarget) {
                    rolloffBin = k
                    break
                }
            }
            rolloffSum += rolloffBin * binHz

            // Spectral flatness = geometric mean / arithmetic mean
            val geoMean = exp(logPowerSum / bins)
            val arithMean = totalPower / bins
            flatnessSum += (geoMean / arithMean).coerceIn(0.0, 1.0)

            // Mel energies -> log -> DCT -> 13 MFCCs
            val logMel = FloatArray(NUM_MEL_FILTERS)
            for (m in 0 until NUM_MEL_FILTERS) {
                var e = 1e-10
                val filter = melBank[m]
                for (k in 0 until bins) {
                    if (filter[k] > 0f) e += power[k] * filter[k]
                }
                logMel[m] = ln(e).toFloat()
            }
            mfccFrames.add(FftMath.dctType2(logMel, NUM_MFCC))

            // Pitch (F0) via normalized autocorrelation (75Hz - 380Hz)
            val f0 = estimateFrameF0(norm, start, frameLen, sampleRate)
            if (f0 in 75f..380f) {
                f0Values.add(f0)
            }
        }

        val rmsDb = FftMath.computeRmsDb(pcm16)
        if (voicedFrameCount < 3 || mfccFrames.isEmpty()) {
            return emptyProfile(rmsDb).copy(snrEstimateDb = snrEstimateDb)
        }

        // MFCC mean & variance
        val mfccMean = FloatArray(NUM_MFCC)
        for (frame in mfccFrames) {
            for (i in 0 until NUM_MFCC) mfccMean[i] += frame[i]
        }
        for (i in 0 until NUM_MFCC) mfccMean[i] /= mfccFrames.size

        val mfccVar = FloatArray(NUM_MFCC)
        for (frame in mfccFrames) {
            for (i in 0 until NUM_MFCC) {
                val d = frame[i] - mfccMean[i]
                mfccVar[i] += d * d
            }
        }
        for (i in 0 until NUM_MFCC) mfccVar[i] = (mfccVar[i] / mfccFrames.size).coerceAtLeast(1e-4f)

        // Pitch stats (robust 10th-90th percentile trimming to remove octave spikes)
        val sortedF0 = f0Values.sorted()
        val f0Mean: Float
        val f0Min: Float
        val f0Max: Float
        val f0Std: Float
        if (sortedF0.size >= 4) {
            val loIdx = (sortedF0.size * 0.1f).toInt()
            val hiIdx = (sortedF0.size * 0.9f).toInt().coerceAtLeast(loIdx + 1).coerceAtMost(sortedF0.size)
            val trimmed = sortedF0.subList(loIdx, hiIdx)
            f0Mean = trimmed.average().toFloat()
            f0Min = trimmed.first()
            f0Max = trimmed.last()
            val v = trimmed.map { (it - f0Mean) * (it - f0Mean) }.average()
            f0Std = sqrt(v).toFloat()
        } else if (sortedF0.isNotEmpty()) {
            f0Mean = sortedF0.average().toFloat()
            f0Min = sortedF0.first()
            f0Max = sortedF0.last()
            f0Std = 15f
        } else {
            f0Mean = 150f; f0Min = 100f; f0Max = 210f; f0Std = 18f
        }

        // Pause pattern & speaking rate
        var pauseFrames = 0
        var pauseRunCount = 0
        var inPause = false
        var currentPauseLen = 0
        val firstVoiced = isVoicedFlags.indexOfFirst { it }.coerceAtLeast(0)
        val lastVoiced = isVoicedFlags.indexOfLast { it }.coerceAtLeast(firstVoiced)
        val activeSpanFrames = (lastVoiced - firstVoiced + 1).coerceAtLeast(1)

        for (i in firstVoiced..lastVoiced) {
            if (!isVoicedFlags[i]) {
                pauseFrames++
                currentPauseLen++
                inPause = true
            } else if (inPause) {
                if (currentPauseLen >= 8) { // >= 80ms real pause
                    pauseRunCount++
                }
                currentPauseLen = 0
                inPause = false
            }
        }
        val pauseRatio = (pauseFrames.toFloat() / activeSpanFrames).coerceIn(0f, 1f)
        val avgPauseMs = if (pauseRunCount > 0) {
            (pauseFrames * 10f / pauseRunCount).coerceIn(60f, 2500f)
        } else {
            160f
        }

        // Syllable nucleus peak detector on smoothed energy envelope
        var syllablePeaks = 0
        var lastPeakFrame = -15
        for (f in 2 until numFrames - 2) {
            if (!isVoicedFlags[f]) continue
            val e = frameEnergies[f]
            if (e > frameEnergies[f - 1] && e >= frameEnergies[f + 1] &&
                e > frameEnergies[f - 2] && e > frameEnergies[f + 2] &&
                (f - lastPeakFrame) >= 12 // min 120ms between syllables
            ) {
                syllablePeaks++
                lastPeakFrame = f
            }
        }
        val voicedDurationSec = voicedFrameCount * 0.01f
        val speakingRate = if (voicedDurationSec > 0.4f) {
            (syllablePeaks / voicedDurationSec).coerceIn(0.8f, 9.5f)
        } else {
            3.2f
        }

        // Frame-to-frame pitch jitter (%) and amplitude shimmer (%) on voiced runs
        var jitterDiffSum = 0.0
        var jitterPairs = 0
        for (i in 1 until f0Values.size) {
            val prev = f0Values[i - 1]
            val curr = f0Values[i]
            val delta = abs(curr - prev)
            if (delta < prev * 0.25f) { // exclude octave jumps / phrase breaks
                jitterDiffSum += (delta / prev.coerceAtLeast(60f))
                jitterPairs++
            }
        }
        val pitchJitterPercent = if (jitterPairs >= 4) {
            ((jitterDiffSum / jitterPairs) * 100.0).toFloat().coerceIn(0.1f, 15f)
        } else 1.5f

        var shimmerDiffSum = 0.0
        var shimmerPairs = 0
        for (i in 1 until voicedEnergies.size) {
            val prev = voicedEnergies[i - 1].coerceAtLeast(1e-4f)
            val curr = voicedEnergies[i].coerceAtLeast(1e-4f)
            val rel = abs(curr - prev) / ((prev + curr) * 0.5f)
            if (rel < 0.8f) {
                shimmerDiffSum += rel
                shimmerPairs++
            }
        }
        val amplitudeShimmerPercent = if (shimmerPairs >= 4) {
            ((shimmerDiffSum / shimmerPairs) * 100.0).toFloat().coerceIn(0.5f, 35f)
        } else 4.2f

        return VoiceprintProfile(
            mfccMean = mfccMean.toList(),
            mfccVariance = mfccVar.toList(),
            f0MeanHz = f0Mean,
            f0MinHz = f0Min,
            f0MaxHz = f0Max,
            f0StdHz = f0Std,
            spectralCentroidHz = (centroidSum / voicedFrameCount).toFloat(),
            spectralRolloffHz = (rolloffSum / voicedFrameCount).toFloat(),
            spectralFlatness = (flatnessSum / voicedFrameCount).toFloat(),
            zeroCrossingRate = (zcrSum / voicedFrameCount).toFloat(),
            speakingRateSyllablesPerSec = speakingRate,
            pauseRatio = pauseRatio,
            avgPauseDurationMs = avgPauseMs,
            rmsDb = rmsDb,
            voicedDurationSec = voicedDurationSec,
            snrEstimateDb = snrEstimateDb,
            pitchJitterPercent = pitchJitterPercent,
            amplitudeShimmerPercent = amplitudeShimmerPercent
        )
    }

    /**
     * Computes 80-dimensional Log-Mel filterbank matrix [frames][80] for ONNX ECAPA-TDNN models.
     */
    fun extractLogMel80(pcm16: ShortArray, sampleRate: Int = 16000): Array<FloatArray> {
        val frameLen = (sampleRate * 0.025).toInt().coerceAtMost(FFT_SIZE)
        val hopLen = (sampleRate * 0.010).toInt().coerceAtLeast(80)
        val numFrames = ((pcm16.size - frameLen) / hopLen).coerceAtLeast(1)
        val window = FftMath.hannWindow(frameLen)
        val melBank = FftMath.buildMelFilterbank(80, FFT_SIZE, sampleRate)
        val real = FloatArray(FFT_SIZE)
        val imag = FloatArray(FFT_SIZE)
        val power = FloatArray(FFT_SIZE / 2 + 1)

        return Array(numFrames) { f ->
            val start = f * hopLen
            real.fill(0f)
            imag.fill(0f)
            for (i in 0 until frameLen) {
                real[i] = (pcm16[start + i] / 32768f) * window[i]
            }
            FftMath.fft(real, imag, inverse = false)
            for (k in power.indices) {
                power[k] = real[k] * real[k] + imag[k] * imag[k]
            }
            FloatArray(80) { m ->
                var e = 1e-10
                val filter = melBank[m]
                for (k in power.indices) {
                    if (filter[k] > 0f) e += power[k] * filter[k]
                }
                ln(e).toFloat()
            }
        }
    }

    private fun estimateFrameF0(signal: FloatArray, start: Int, len: Int, sampleRate: Int): Float {
        val minLag = (sampleRate / 380).coerceAtLeast(20)
        val maxLag = (sampleRate / 75).coerceAtMost(len - 2)
        if (maxLag <= minLag) return 0f

        var zeroLagEnergy = 0f
        for (i in 0 until len) {
            val s = signal[start + i]
            zeroLagEnergy += s * s
        }
        if (zeroLagEnergy < 1e-5f) return 0f

        val span = maxLag - minLag + 1
        val corrs = FloatArray(span)
        var globalMax = 0f
        var globalMaxLag = -1

        for (idx in 0 until span) {
            val lag = minLag + idx
            var corr = 0f
            var normA = 0f
            var normB = 0f
            val limit = len - lag
            for (i in 0 until limit) {
                val a = signal[start + i]
                val b = signal[start + i + lag]
                corr += a * b
                normA += a * a
                normB += b * b
            }
            val denom = sqrt(normA * normB)
            val normCorr = if (denom > 1e-6f) corr / denom else 0f
            corrs[idx] = normCorr
            if (normCorr > globalMax) {
                globalMax = normCorr
                globalMaxLag = lag
            }
        }

        if (globalMax < 0.35f) return 0f

        // First-strong-peak selection avoids octave-halving (2*T0 subharmonic) on higher voices
        val peakThreshold = globalMax * 0.88f
        for (idx in 1 until span - 1) {
            val c = corrs[idx]
            if (c >= peakThreshold && c >= corrs[idx - 1] && c >= corrs[idx + 1]) {
                return sampleRate.toFloat() / (minLag + idx)
            }
        }
        return if (globalMaxLag > 0) sampleRate.toFloat() / globalMaxLag else 0f
    }

    private fun emptyProfile(rmsDb: Float): VoiceprintProfile = VoiceprintProfile(
        mfccMean = List(NUM_MFCC) { 0f },
        mfccVariance = List(NUM_MFCC) { 1f },
        f0MeanHz = 0f,
        f0MinHz = 0f,
        f0MaxHz = 0f,
        f0StdHz = 0f,
        spectralCentroidHz = 0f,
        spectralRolloffHz = 0f,
        spectralFlatness = 0f,
        zeroCrossingRate = 0f,
        speakingRateSyllablesPerSec = 0f,
        pauseRatio = 1f,
        avgPauseDurationMs = 0f,
        rmsDb = rmsDb,
        voicedDurationSec = 0f,
        snrEstimateDb = 0f
    )
}
