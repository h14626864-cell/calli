package com.example.shizuku

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Build
import android.os.ParcelFileDescriptor
import kotlin.math.abs
import kotlin.system.exitProcess

/**
 * Runs in the Shizuku user-service process (shell identity). Opens the call's far-end audio
 * (VOICE_DOWNLINK first, VOICE_CALL as fallback) and streams 16 kHz mono PCM16 through a pipe.
 */
class AudioCaptureUserService() : IAudioCaptureService.Stub() {

    // Shizuku v13 tries this constructor first.
    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : this()

    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var running = false
    private var worker: Thread? = null
    @Volatile private var status: String = "idle"

    override fun destroy() {
        stopCapture()
        exitProcess(0)
    }

    override fun getStatus(): String = status

    @Synchronized
    override fun startCapture(): ParcelFileDescriptor {
        stopCapture()
        try {
            ShellEnv.ensureReady()
        } catch (t: Throwable) {
            throw IllegalStateException("shell env: ${t.javaClass.simpleName} ${t.message}")
        }

        val errors = StringBuilder()
        var chosen: AudioRecord? = null
        var chosenRate = 16000
        var chosenName = ""
        var fallback: AudioRecord? = null
        var fallbackRate = 16000
        var fallbackName = ""

        val candidates = listOf(3 to "VOICE_DOWNLINK", 4 to "VOICE_CALL")
        loop@ for ((source, name) in candidates) {
            for (rate in intArrayOf(16000, 48000)) {
                val rec = try {
                    createRecord(source, rate).also { it.startRecording() }
                } catch (t: Throwable) {
                    errors.append("$name@$rate: ${t.javaClass.simpleName} ${t.message}; ")
                    continue
                }
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    errors.append("$name@$rate not recording; ")
                    rec.release()
                    continue
                }
                if (!isSilent(rec)) {
                    chosen = rec; chosenRate = rate; chosenName = name
                    break@loop
                }
                if (fallback == null) {
                    fallback = rec; fallbackRate = rate; fallbackName = name
                } else {
                    rec.release()
                }
                continue@loop // this source works at this rate; no need to try the other rate
            }
        }
        if (chosen == null && fallback != null) {
            chosen = fallback; chosenRate = fallbackRate; chosenName = fallbackName
        } else if (fallback != null && fallback !== chosen) {
            fallback.release()
        }
        val rec = chosen ?: run {
            status = "failed: $errors"
            throw IllegalStateException(status)
        }

        status = "$chosenName@$chosenRate"
        val pipe = ParcelFileDescriptor.createPipe()
        val readSide = pipe[0]
        val writeSide = pipe[1]
        recorder = rec
        running = true
        val ratio = chosenRate / 16000
        worker = Thread({
            val out = ParcelFileDescriptor.AutoCloseOutputStream(writeSide)
            val inBuf = ShortArray(1600 * ratio)
            val bytes = ByteArray(1600 * 2)
            try {
                while (running) {
                    val n = rec.read(inBuf, 0, inBuf.size)
                    if (n < 0) break
                    if (n == 0) continue
                    val outSamples = n / ratio
                    for (i in 0 until outSamples) {
                        val v = if (ratio == 1) {
                            inBuf[i].toInt()
                        } else {
                            var sum = 0
                            for (k in 0 until ratio) sum += inBuf[i * ratio + k]
                            sum / ratio
                        }
                        bytes[2 * i] = (v and 0xFF).toByte()
                        bytes[2 * i + 1] = ((v shr 8) and 0xFF).toByte()
                    }
                    out.write(bytes, 0, outSamples * 2)
                }
            } catch (_: Throwable) {
                // reader closed the pipe or recorder stopped
            } finally {
                try { out.close() } catch (_: Throwable) {}
                try { rec.stop() } catch (_: Throwable) {}
                try { rec.release() } catch (_: Throwable) {}
            }
        }, "aman-far-end-capture").also { it.start() }
        return readSide
    }

    @Synchronized
    override fun stopCapture() {
        running = false
        try { recorder?.stop() } catch (_: Throwable) {}
        try { worker?.join(500) } catch (_: Throwable) {}
        recorder = null
        worker = null
    }

    private fun isSilent(rec: AudioRecord): Boolean {
        val buf = ShortArray(1600)
        var peak = 0
        repeat(3) {
            val n = rec.read(buf, 0, buf.size)
            for (i in 0 until maxOf(n, 0)) peak = maxOf(peak, abs(buf[i].toInt()))
        }
        return peak == 0
    }

    private fun createRecord(source: Int, rate: Int): AudioRecord {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val builder = AudioRecord.Builder()
        if (Build.VERSION.SDK_INT >= 31) {
            val m = AudioRecord.Builder::class.java.getDeclaredMethod("setContext", Context::class.java)
            m.isAccessible = true
            m.invoke(builder, ShellEnv.context())
        }
        builder.setAudioSource(source)
        builder.setAudioFormat(format)
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min > 0) builder.setBufferSizeInBytes(8 * min)
        return builder.build()
    }
}
