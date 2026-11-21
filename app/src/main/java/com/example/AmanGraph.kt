package com.example

import android.content.Context
import com.example.ai.GeminiVoiceAnalyzer
import com.example.data.AmanDatabase
import com.example.data.ContactsRepository
import com.example.data.SettingsRepository
import com.example.ml.AntiSpoofDetector
import com.example.ml.AudioDenoiser
import com.example.ml.CompositeAudioDenoiser
import com.example.ml.CompositeSpeakerVerifier
import com.example.ml.OnnxAntiSpoofDetector
import com.example.ml.SpeakerVerifier
import com.example.pipeline.LiveCallPipeline
import com.example.service.AmanServiceBridge

/**
 * Process-wide lazy dependency container shared by MainActivity, InCallActivity,
 * AmanInCallService, and CallProtectionService so incoming calls on a locked device
 * can match local Room voiceprints and run live analysis immediately.
 *
 * NOTE: Firebase App Check is intentionally NOT initialized here; it is always wired
 * inside Activity.onCreate(savedInstanceState) via configureAppCheck(this, intent).
 */
class AmanGraph private constructor(appContext: Context) {

    val database: AmanDatabase = AmanDatabase.getInstance(appContext)
    val settingsRepo: SettingsRepository = SettingsRepository(appContext)
    val contactsRepo: ContactsRepository = ContactsRepository(appContext, database.protectedContactDao())
    val denoiser: AudioDenoiser = CompositeAudioDenoiser(appContext)
    val verifier: SpeakerVerifier = CompositeSpeakerVerifier(appContext)
    val antiSpoofDetector: AntiSpoofDetector = OnnxAntiSpoofDetector(appContext)
    val geminiAnalyzer: GeminiVoiceAnalyzer = GeminiVoiceAnalyzer(appContext)
    val pipeline: LiveCallPipeline = LiveCallPipeline(
        context = appContext,
        denoiser = denoiser,
        verifier = verifier,
        antiSpoofDetector = antiSpoofDetector,
        geminiAnalyzer = geminiAnalyzer,
        callRecordDao = database.callRecordDao()
    ).also {
        AmanServiceBridge.activePipeline = it
    }

    companion object {
        @Volatile
        private var instance: AmanGraph? = null

        fun get(context: Context): AmanGraph {
            return instance ?: synchronized(this) {
                instance ?: AmanGraph(context.applicationContext).also { instance = it }
            }
        }
    }
}
