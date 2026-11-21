package com.example

import com.example.ml.AntiSpoofConfig
import com.example.ml.AntiSpoofRollingTracker
import com.example.ml.QualityRejectReason
import com.example.model.RiskLevel
import com.example.model.SensitivityLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class AntiSpoofDetectorUnitTest {

    @Test
    fun `extractWaveWindow takes most recent 64600 samples from 5s 80000-sample chunk without normalization`() {
        val totalSamples = 80000
        val rawChunk = ShortArray(totalSamples) { idx ->
            // Deterministic ramp so we can verify exact tail slicing
            ((idx - 40000) % 30000).toShort()
        }

        val window = AntiSpoofConfig.extractWaveWindow(rawChunk, AntiSpoofConfig.WINDOW_SAMPLES)
        assertEquals(64600, window.size)

        val expectedFirstIdx = totalSamples - 64600 // 15400
        val expectedFirstFloat = (rawChunk[expectedFirstIdx] / 32768.0f).coerceIn(-1f, 1f)
        val expectedLastFloat = (rawChunk[totalSamples - 1] / 32768.0f).coerceIn(-1f, 1f)

        assertEquals(expectedFirstFloat, window.first(), 1e-6f)
        assertEquals(expectedLastFloat, window.last(), 1e-6f)
        assertTrue(window.all { it in -1.0f..1.0f })
    }

    @Test
    fun `extractWaveWindow repeats and tiles short chunks to exact 64600 length`() {
        val shortChunk = shortArrayOf(3276, -3276, 16384, -16384)
        val window = AntiSpoofConfig.extractWaveWindow(shortChunk, AntiSpoofConfig.WINDOW_SAMPLES)

        assertEquals(64600, window.size)
        for (i in 0 until 20) {
            val expected = (shortChunk[i % shortChunk.size] / 32768.0f).coerceIn(-1f, 1f)
            assertEquals(expected, window[i], 1e-6f)
        }
    }

    @Test
    fun `AntiSpoofRollingTracker averages over last 6 chunks and drops older scores`() {
        val tracker = AntiSpoofRollingTracker(maxChunks = 6)
        assertNull(tracker.averageScore())

        // Null scores are ignored
        tracker.addScore(null)
        assertNull(tracker.averageScore())

        val scores = listOf(1.0f, 2.0f, 3.0f, 4.0f, 5.0f, 6.0f)
        scores.forEach { tracker.addScore(it) }
        assertEquals(6, tracker.count())
        assertEquals(3.5f, tracker.averageScore()!!, 1e-5f)

        // Adding 7th score (7.0f) drops 1.0f -> average of [2,3,4,5,6,7] = 4.5f
        tracker.addScore(7.0f)
        assertEquals(6, tracker.count())
        assertEquals(4.5f, tracker.averageScore()!!, 1e-5f)
    }

    @Test
    fun `uncalibrated detector NEVER changes synthetic indicator or verdict`() {
        val baseSynth = 0.14f
        val baseScam = 0.08f
        val similarity = 82

        val baseline = AntiSpoofConfig.fuseVerdictWithCalibrationRule(
            baseSyntheticIndicator = baseSynth,
            effectiveScamIndicator = baseScam,
            speakerSimilarityPercent = similarity,
            detectorRollingScore = null,
            calibratedThreshold = null,
            sensitivity = SensitivityLevel.BALANCED
        )

        // Feed extreme spoof-like score (-25.0f) and extreme human-like score (+25.0f) while uncalibrated
        val withExtremeNegativeScore = AntiSpoofConfig.fuseVerdictWithCalibrationRule(
            baseSyntheticIndicator = baseSynth,
            effectiveScamIndicator = baseScam,
            speakerSimilarityPercent = similarity,
            detectorRollingScore = -25.0f,
            calibratedThreshold = null,
            sensitivity = SensitivityLevel.BALANCED
        )

        val withExtremePositiveScore = AntiSpoofConfig.fuseVerdictWithCalibrationRule(
            baseSyntheticIndicator = baseSynth,
            effectiveScamIndicator = baseScam,
            speakerSimilarityPercent = similarity,
            detectorRollingScore = 25.0f,
            calibratedThreshold = null,
            sensitivity = SensitivityLevel.BALANCED
        )

        assertFalse(withExtremeNegativeScore.isDetectorCalibrated)
        assertNull(withExtremeNegativeScore.detectorSpoofIndicator)
        assertEquals(baseline.verdict, withExtremeNegativeScore.verdict)
        assertEquals(baseline.combinedSyntheticIndicator, withExtremeNegativeScore.combinedSyntheticIndicator, 1e-6f)
        assertEquals(baseline.fusedRiskScore, withExtremeNegativeScore.fusedRiskScore, 1e-6f)

        assertEquals(baseline.verdict, withExtremePositiveScore.verdict)
        assertEquals(baseline.combinedSyntheticIndicator, withExtremePositiveScore.combinedSyntheticIndicator, 1e-6f)
        assertEquals(baseline.fusedRiskScore, withExtremePositiveScore.fusedRiskScore, 1e-6f)
    }

    @Test
    fun `calibrated detector can raise verdict to SUSPICIOUS but NEVER to DANGER by itself without a scam cue`() {
        // Calibrated threshold = 0.50f; detector score = -6.0f (strongly below threshold => high spoof indicator)
        val fusionNoScam = AntiSpoofConfig.fuseVerdictWithCalibrationRule(
            baseSyntheticIndicator = 0.25f,
            effectiveScamIndicator = 0.05f, // No scam cue
            speakerSimilarityPercent = 78,
            detectorRollingScore = -6.0f,
            calibratedThreshold = 0.50f,
            sensitivity = SensitivityLevel.BALANCED
        )

        assertTrue(fusionNoScam.isDetectorCalibrated)
        assertNotNull(fusionNoScam.detectorSpoofIndicator)
        assertTrue(fusionNoScam.detectorSpoofIndicator!! > 0.90f)
        // Must raise to SUSPICIOUS, never DANGER when scam cue is absent
        assertEquals(RiskLevel.SUSPICIOUS, fusionNoScam.verdict)

        // When a scam cue IS present alongside the spoof signal, DANGER is reachable
        val fusionWithScam = AntiSpoofConfig.fuseVerdictWithCalibrationRule(
            baseSyntheticIndicator = 0.65f,
            effectiveScamIndicator = 0.78f, // Strong scam cue present
            speakerSimilarityPercent = 40,
            detectorRollingScore = -6.0f,
            calibratedThreshold = 0.50f,
            sensitivity = SensitivityLevel.BALANCED
        )
        assertEquals(RiskLevel.DANGER, fusionWithScam.verdict)
    }

    @Test
    fun `audio quality gate rejects clipping and too-quiet chunks`() {
        val quietChunk = ShortArray(16000) { 2 }
        val quietGate = AntiSpoofConfig.evaluateQualityGate(quietChunk, snrEstimateDb = 15f)
        assertFalse(quietGate.isUsable)
        assertEquals(QualityRejectReason.TOO_QUIET, quietGate.rejectReason)

        val clippedChunk = ShortArray(16000) { idx ->
            if (idx % 2 == 0) 32700 else -32700
        }
        val clipGate = AntiSpoofConfig.evaluateQualityGate(clippedChunk, snrEstimateDb = 18f)
        assertFalse(clipGate.isUsable)
        assertEquals(QualityRejectReason.CLIPPING, clipGate.rejectReason)

        val cleanSpeechLike = ShortArray(16000) { idx ->
            (sin(2.0 * Math.PI * 220.0 * idx / 16000.0) * 9000).toInt().toShort()
        }
        val cleanGate = AntiSpoofConfig.evaluateQualityGate(cleanSpeechLike, snrEstimateDb = 18f)
        assertTrue(cleanGate.isUsable)
        assertNull(cleanGate.rejectReason)
    }
}
