package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

data class OpenedAudioRecorder(
    val recorder: AudioRecord,
    val sourceLabel: String,
    val bufferSizeBytes: Int,
    val noiseSuppressor: NoiseSuppressor?,
    val echoCanceler: AcousticEchoCanceler?
) {
    fun releaseSafely() {
        try { noiseSuppressor?.release() } catch (_: Exception) {}
        try { echoCanceler?.release() } catch (_: Exception) {}
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        } catch (_: Exception) {}
        try { recorder.release() } catch (_: Exception) {}
    }
}

object MicCaptureController {

    private const val TAG = "MicCaptureController"
    const val SAMPLE_RATE = 16000

    /**
     * Opens an AudioRecord stream.
     * IMPORTANT: During active calls (`attachEchoCanceler = false`), AcousticEchoCanceler MUST be
     * disabled so Android does NOT subtract the caller's voice coming from the speakerphone!
     */
    @SuppressLint("MissingPermission")
    fun openRecorder(
        attachHardwareEffects: Boolean = false,
        attachEchoCanceler: Boolean = false,
        startCandidateIndex: Int = 0
    ): OpenedAudioRecorder? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SAMPLE_RATE / 2)
        val bufferSize = minBuf * 2

        val allCandidates = buildList {
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION")
            add(MediaRecorder.AudioSource.MIC to "MIC")
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                add(MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED")
            }
            add(MediaRecorder.AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION")
        }
        val ordered = allCandidates.drop(startCandidateIndex.coerceIn(0, allCandidates.lastIndex)) +
            allCandidates.take(startCandidateIndex.coerceIn(0, allCandidates.lastIndex))

        for ((source, label) in ordered) {
            try {
                val rec = AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    var ns: NoiseSuppressor? = null
                    var aec: AcousticEchoCanceler? = null
                    val sid = rec.audioSessionId
                    if (attachHardwareEffects && NoiseSuppressor.isAvailable()) {
                        ns = NoiseSuppressor.create(sid)?.apply { enabled = true }
                    }
                    if (attachEchoCanceler && AcousticEchoCanceler.isAvailable()) {
                        aec = AcousticEchoCanceler.create(sid)?.apply { enabled = true }
                    }
                    Log.d(TAG, "Opened AudioRecord source=$label, NS=${ns != null}, AEC=${aec != null}")
                    return OpenedAudioRecorder(rec, label, bufferSize, ns, aec)
                } else {
                    rec.release()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to open AudioRecord source=$label", e)
            }
        }
        return null
    }

    /**
     * Records up to [maxDurationSec] seconds of 16kHz mono PCM while emitting live normalized amplitude
     * and elapsed seconds. Stops early if [shouldStop] returns true.
     */
    suspend fun recordSample(
        maxDurationSec: Int,
        onAmplitude: (Float) -> Unit,
        onProgressSec: (Int) -> Unit,
        shouldStop: () -> Boolean
    ): ShortArray = recordRawClipWithMeter(
        maxDurationSec = maxDurationSec,
        onMeterUpdate = { amp, _, _ -> onAmplitude(amp) },
        onProgressSec = onProgressSec,
        shouldStop = shouldStop
    )

    /**
     * Captures raw 16kHz mono PCM using the exact same call capture path (no NoiseSuppressor,
     * no AEC, no AGC) while reporting live level (normalized amplitude + dBFS) and clipping indicator.
     */
    suspend fun recordRawClipWithMeter(
        maxDurationSec: Int,
        onMeterUpdate: (normalizedAmp: Float, rmsDb: Float, isClippingFrame: Boolean) -> Unit,
        onProgressSec: (Int) -> Unit,
        shouldStop: () -> Boolean
    ): ShortArray = withContext(Dispatchers.IO) {
        val opened = openRecorder(attachHardwareEffects = false, attachEchoCanceler = false)
            ?: throw IllegalStateException("Microphone unavailable or permission missing.")
        val totalSamplesTarget = SAMPLE_RATE * maxDurationSec
        val captured = ArrayList<Short>(totalSamplesTarget.coerceAtMost(SAMPLE_RATE * 65))
        val readBuf = ShortArray(1600) // 100ms frame
        try {
            opened.recorder.startRecording()
            var lastReportedSec = -1
            while (currentCoroutineContext().isActive && !shouldStop() && captured.size < totalSamplesTarget) {
                val read = opened.recorder.read(readBuf, 0, readBuf.size)
                if (read > 0) {
                    var sumSq = 0.0
                    var clippedInFrame = 0
                    for (i in 0 until read) {
                        val s = readBuf[i]
                        captured.add(s)
                        val a = kotlin.math.abs(s.toInt())
                        if (a >= 32600) clippedInFrame++
                        val n = s / 32768.0
                        sumSq += n * n
                    }
                    val rms = sqrt(sumSq / read).toFloat()
                    val rmsDb = (20.0 * kotlin.math.log10(rms.toDouble().coerceAtLeast(1e-5))).toFloat()
                    val isClipping = clippedInFrame >= 3
                    onMeterUpdate((rms * 4.2f).coerceIn(0.05f, 1f), rmsDb, isClipping)
                    val sec = captured.size / SAMPLE_RATE
                    if (sec != lastReportedSec) {
                        lastReportedSec = sec
                        onProgressSec(sec)
                    }
                }
            }
        } finally {
            opened.releaseSafely()
        }
        ShortArray(captured.size) { captured[it] }
    }

    /**
     * Quick 3.5-second live microphone capture probe used for "Mic test during call" diagnostics.
     * Returns peak RMS dBFS and whether active signal was captured.
     */
    suspend fun runMicCaptureProbe(
        durationSec: Int = 4,
        onAmplitude: (Float) -> Unit
    ): Pair<Float, String> = withContext(Dispatchers.IO) {
        val opened = openRecorder(attachHardwareEffects = false)
            ?: return@withContext (-90f to "UNAVAILABLE")
        val readBuf = ShortArray(1600)
        var peakRmsDb = -90f
        var nonZeroSamples = 0
        val totalFrames = durationSec * 10
        try {
            opened.recorder.startRecording()
            for (frame in 0 until totalFrames) {
                if (!currentCoroutineContext().isActive) break
                val read = opened.recorder.read(readBuf, 0, readBuf.size)
                if (read > 0) {
                    val slice = if (read == readBuf.size) readBuf else readBuf.copyOf(read)
                    val db = FftMath.computeRmsDb(slice)
                    if (db > peakRmsDb) peakRmsDb = db
                    for (i in 0 until read) {
                        if (readBuf[i].toInt() != 0) nonZeroSamples++
                    }
                    val amp = ((db + 65f) / 55f).coerceIn(0.05f, 1f)
                    onAmplitude(amp)
                }
            }
        } finally {
            opened.releaseSafely()
        }
        val status = if (nonZeroSamples == 0 || peakRmsDb < -58f) "SILENCED" else "SUPPORTED"
        peakRmsDb to status
    }
}
