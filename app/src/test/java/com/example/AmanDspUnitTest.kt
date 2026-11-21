package com.example

import com.example.audio.AcousticFeatureExtractor
import com.example.audio.WavEncoder
import com.example.ml.AcousticVoiceprintVerifier
import com.example.ml.KotlinSpectralDenoiser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AmanDspUnitTest {

    private fun synthesizeVoiceLikeSignal(
        durationSec: Int,
        f0Hz: Double,
        formantBoostHz: Double,
        sampleRate: Int = 16000
    ): ShortArray {
        val total = durationSec * sampleRate
        return ShortArray(total) { i ->
            val t = i.toDouble() / sampleRate
            // Modulate speech cadence (syllables + brief pauses)
            val syllableEnv = if ((t % 1.2) < 0.95) {
                0.55 + 0.45 * sin(2.0 * PI * 3.5 * t)
            } else {
                0.02
            }
            val fundamental = sin(2.0 * PI * f0Hz * t)
            val h2 = 0.55 * sin(2.0 * PI * (f0Hz * 2.0) * t)
            val h3 = 0.35 * sin(2.0 * PI * (f0Hz * 3.0) * t)
            val formant = 0.40 * sin(2.0 * PI * formantBoostHz * t)
            val sample = syllableEnv * (fundamental + h2 + h3 + formant) * 0.28
            (sample.coerceIn(-0.98, 0.98) * 32767.0).toInt().toShort()
        }
    }

    @Test
    fun voiceprintExtractionAndSameVsDifferentSpeakerMatch() {
        val verifier = AcousticVoiceprintVerifier()
        val denoiser = KotlinSpectralDenoiser()

        val speakerA1 = synthesizeVoiceLikeSignal(durationSec = 5, f0Hz = 125.0, formantBoostHz = 650.0)
        val speakerA2 = synthesizeVoiceLikeSignal(durationSec = 5, f0Hz = 128.0, formantBoostHz = 670.0)
        val speakerB = synthesizeVoiceLikeSignal(durationSec = 5, f0Hz = 255.0, formantBoostHz = 1950.0)

        val denoisedA1 = denoiser.denoise(speakerA1)
        val denoisedA2 = denoiser.denoise(speakerA2)
        val denoisedB = denoiser.denoise(speakerB)

        val vpA1 = verifier.extractVoiceprint(denoisedA1)
        val vpA2 = verifier.extractVoiceprint(denoisedA2)
        val vpB = verifier.extractVoiceprint(denoisedB)

        assertEquals(13, vpA1.mfccMean.size)
        assertEquals(13, vpA1.mfccVariance.size)
        assertTrue("F0 should be in valid speech range", vpA1.f0MeanHz in 90f..170f)
        assertTrue("Speaker B pitch should be higher", vpB.f0MeanHz > vpA1.f0MeanHz + 60f)

        val sameMatch = verifier.compareVoiceprints(vpA1, vpA2)
        val diffMatch = verifier.compareVoiceprints(vpA1, vpB)

        assertTrue(
            "Same speaker (${sameMatch.similarityPercent}%) should score significantly higher than different speaker (${diffMatch.similarityPercent}%)",
            sameMatch.similarityPercent > diffMatch.similarityPercent + 15
        )
        assertTrue("Confidence/similarity must never report 100%", sameMatch.similarityPercent < 100)
    }

    @Test
    fun wavEncoderProducesValidRiffHeader() {
        val pcm = ShortArray(16000) { 0 }
        val wav = WavEncoder.encodePcm16ToWav(pcm, sampleRate = 16000, channels = 1)
        assertEquals(44 + pcm.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
    }
}
