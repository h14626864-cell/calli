package com.example.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object WavEncoder {

    fun encodePcm16ToWav(pcm16: ShortArray, sampleRate: Int = 16000, channels: Int = 1): ByteArray {
        val dataSize = pcm16.size * 2
        val totalSize = 44 + dataSize
        val buffer = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)

        // RIFF header
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataSize)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))

        // fmt subchunk
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16) // PCM chunk size
        buffer.putShort(1) // PCM format
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * channels * 2) // byteRate
        buffer.putShort((channels * 2).toShort()) // blockAlign
        buffer.putShort(16) // bitsPerSample

        // data subchunk
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataSize)
        for (sample in pcm16) {
            buffer.putShort(sample)
        }
        return buffer.array()
    }
}

/**
 * Decodes user-selected audio files (WAV, MP3, M4A, AAC, OGG, 3GP) via MediaExtractor + MediaCodec
 * into 16kHz mono 16-bit PCM for Demo Mode replay through the exact live pipeline.
 */
object AudioFileDecoder {

    suspend fun decodeUriToMono16k(context: Context, uri: Uri): ShortArray = withContext(Dispatchers.IO) {
        // Fast path: check if file is already a standard PCM WAV
        tryDecodeRawWav(context, uri)?.let { return@withContext it }

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(i)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = trackFormat
                    break
                }
            }
            require(audioTrackIndex >= 0 && format != null) { "No audio track found in selected file." }

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            var srcSampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            val codec = MediaCodec.createDecoderByType(mime)
            val rawOut = ByteArrayOutputStream()
            try {
                codec.configure(format, null, null, 0)
                codec.start()

                val info = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false
                val maxOutputBytes = 16000 * 2 * 2 * 180 // cap at ~3 mins stereo safety limit

                while (!sawOutputEos && rawOut.size() < maxOutputBytes) {
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                    when {
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && info.size > 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val chunk = ByteArray(info.size)
                                outBuf.get(chunk)
                                rawOut.write(chunk)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEos = true
                            }
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val newFmt = codec.outputFormat
                            if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                srcSampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                srcChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                    }
                }
            } finally {
                try { codec.stop() } catch (_: Exception) {}
                try { codec.release() } catch (_: Exception) {}
            }

            val bytes = rawOut.toByteArray()
            val shortCount = bytes.size / 2
            val interleaved = ShortArray(shortCount)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(interleaved)

            val mono = downmixToMono(interleaved, srcChannels)
            resampleLinear(mono, srcSampleRate, 16000)
        } finally {
            extractor.release()
        }
    }

    private fun tryDecodeRawWav(context: Context, uri: Uri): ShortArray? {
        return try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            if (bytes.size < 44) return null
            val header = String(bytes, 0, 4, Charsets.US_ASCII)
            val wave = String(bytes, 8, 4, Charsets.US_ASCII)
            if (header != "RIFF" || wave != "WAVE") return null

            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val audioFormat = bb.getShort(20).toInt()
            if (audioFormat != 1) return null // Only uncompressed PCM
            val channels = bb.getShort(22).toInt().coerceAtLeast(1)
            val sampleRate = bb.getInt(24).coerceAtLeast(8000)
            val bitsPerSample = bb.getShort(34).toInt()
            if (bitsPerSample != 16) return null

            // Locate "data" chunk
            var pos = 12
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val size = bb.getInt(pos + 4).coerceAtLeast(0)
                if (id == "data") {
                    val dataStart = pos + 8
                    val available = (bytes.size - dataStart).coerceAtMost(size)
                    val count = available / 2
                    val interleaved = ShortArray(count)
                    ByteBuffer.wrap(bytes, dataStart, count * 2)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .asShortBuffer()
                        .get(interleaved)
                    val mono = downmixToMono(interleaved, channels)
                    return resampleLinear(mono, sampleRate, 16000)
                }
                pos += 8 + size + (size and 1)
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun downmixToMono(interleaved: ShortArray, channels: Int): ShortArray {
        if (channels <= 1) return interleaved
        val frames = interleaved.size / channels
        return ShortArray(frames) { i ->
            var sum = 0
            for (c in 0 until channels) {
                sum += interleaved[i * channels + c].toInt()
            }
            (sum / channels).toShort()
        }
    }

    private fun resampleLinear(input: ShortArray, srcRate: Int, dstRate: Int): ShortArray {
        if (srcRate == dstRate || input.isEmpty()) return input
        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = (input.size / ratio).toInt().coerceAtLeast(1)
        return ShortArray(outLen) { i ->
            val srcPos = i * ratio
            val idx = srcPos.toInt().coerceIn(0, input.lastIndex)
            val nextIdx = (idx + 1).coerceAtMost(input.lastIndex)
            val frac = srcPos - idx
            val sample = input[idx] * (1.0 - frac) + input[nextIdx] * frac
            sample.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
