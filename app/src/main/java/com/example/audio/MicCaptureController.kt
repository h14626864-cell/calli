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

        val allCandidates = candidates(includeCallSources = false)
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
     * Audio sources in the order the call path should try them: the carrier line first
     * (VOICE_CALL, then VOICE_DOWNLINK), then the microphone sources. Only some ROMs let a
     * third-party dialer read the call sources; everywhere else they open and deliver digital
     * silence, which [openAudibleRecorder] detects and skips.
     */
    private fun candidates(includeCallSources: Boolean): List<Pair<Int, String>> {
        val list = mutableListOf<Pair<Int, String>>()
        if (includeCallSources) {
            list.add(MediaRecorder.AudioSource.VOICE_CALL to "VOICE_CALL")
            list.add(MediaRecorder.AudioSource.VOICE_DOWNLINK to "VOICE_DOWNLINK")
        }
        list.add(MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION")
        list.add(MediaRecorder.AudioSource.MIC to "MIC")
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            list.add(MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED")
        }
        list.add(MediaRecorder.AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION")
        return list
    }

    /**
     * Opens the first source that actually delivers sound, walking [candidates] in order with no
     * user interaction. A source that opens but only returns zeros (what a locked phone does with
     * VOICE_CALL / VOICE_DOWNLINK) is released and the next one is tried, so the app never records
     * silence while a better source is available.
     */
    @SuppressLint("MissingPermission")
    fun openAudibleRecorder(
        attachHardwareEffects: Boolean = false,
        attachEchoCanceler: Boolean = false,
        includeCallSources: Boolean = true
    ): OpenedAudioRecorder? {
        var firstOpened: OpenedAudioRecorder? = null
        for ((source, label) in candidates(includeCallSources)) {
            val opened = openSource(source, label, attachHardwareEffects, attachEchoCanceler) ?: continue
            if (probeSource(opened)) {
                Log.i(TAG, "Audible capture source: $label")
                if (firstOpened != null && firstOpened !== opened) firstOpened.releaseSafely()
                return opened
            }
            Log.i(TAG, "Source $label opened but stayed silent - skipping")
            if (firstOpened == null) firstOpened = opened else opened.releaseSafely()
        }
        if (firstOpened != null) {
            Log.w(TAG, "No source delivered sound; using ${firstOpened.sourceLabel} anyway")
        }
        return firstOpened
    }

    /** Starts the recorder briefly and reports whether any non-zero sample arrived. */
    @SuppressLint("MissingPermission")
    private fun probeSource(opened: OpenedAudioRecorder): Boolean {
        var audible = false
        try {
            opened.recorder.startRecording()
            val buffer = ShortArray(1600)
            var peak = 0
            var frames = 0
            while (frames < 4 && peak == 0) {
                val read = opened.recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    for (i in 0 until read) {
                        val value = kotlin.math.abs(buffer[i].toInt())
                        if (value > peak) peak = value
                    }
                }
                frames++
            }
            audible = peak > 0
        } catch (t: Throwable) {
            Log.w(TAG, "Probe failed for ${opened.sourceLabel}", t)
        } finally {
            try {
                if (opened.recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    opened.recorder.stop()
                }
            } catch (_: Throwable) {
            }
        }
        return audible
    }

    /** Opens one specific audio source, or null when it does not initialise on this device. */
    @SuppressLint("MissingPermission")
    private fun openSource(
        source: Int,
        label: String,
        attachHardwareEffects: Boolean,
        attachEchoCanceler: Boolean
    ): OpenedAudioRecorder? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(SAMPLE_RATE / 2)
        val bufferSize = minBuf * 2
        return try {
            val rec = AudioRecord(
                source,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return null
            }
            var ns: NoiseSuppressor? = null
            var aec: AcousticEchoCanceler? = null
            val sid = rec.audioSessionId
            if (attachHardwareEffects && NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sid)?.apply { enabled = true }
            }
            if (attachEchoCanceler && AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sid)?.apply { enabled = true }
            }
            OpenedAudioRecorder(rec, label, bufferSize, ns, aec)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to open AudioRecord source=$label", e)
            null
        }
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
