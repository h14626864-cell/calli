package com.example.data

import android.content.Context
import com.example.ml.AntiSpoofConfig
import com.example.model.TestLabClip
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class TestLabExportOutcome(
    val exportRootDirPath: String,
    val realDirPath: String,
    val fakeDirPath: String,
    val csvFilePath: String,
    val zipFilePath: String,
    val realExportedCount: Int,
    val fakeExportedCount: Int
)

/**
 * Local 16 kHz mono PCM16 WAV file manager and dataset exporter for the Test Lab:
 * - Saves each recorded raw clip as a standard 16 kHz mono PCM16 .wav file.
 * - Reads .wav files back into ShortArray for re-scoring when antispoof.onnx is loaded.
 * - Exports labeled clips into clips/real/ and clips/fake/ (exact directory layout
 *   expected by eval_detector.py), plus clips/scores_labels.csv and clips_export.zip.
 */
object TestLabStorage {

    private const val CLIPS_INTERNAL_DIR = "test_lab_clips"

    fun clipsDir(context: Context): File {
        return File(context.filesDir, CLIPS_INTERNAL_DIR).apply { mkdirs() }
    }

    /**
     * Writes 16 kHz mono 16-bit PCM samples to a standard RIFF WAVE file.
     */
    fun writeWav16kMono(
        destFile: File,
        pcm16: ShortArray,
        sampleRate: Int = AntiSpoofConfig.SAMPLE_RATE
    ) {
        destFile.parentFile?.mkdirs()
        val pcmBytes = ByteArray(pcm16.size * 2)
        ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm16)

        val totalDataLen = pcmBytes.size + 36
        val byteRate = sampleRate * 2 // 16-bit mono = 2 bytes per sample

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // AudioFormat = 1 (PCM)
            putShort(1) // NumChannels = 1 (mono)
            putInt(sampleRate)
            putInt(byteRate)
            putShort(2) // BlockAlign = 2
            putShort(16) // BitsPerSample = 16
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmBytes.size)
        }.array()

        FileOutputStream(destFile).use { out ->
            out.write(header)
            out.write(pcmBytes)
        }
    }

    /**
     * Reads a 16 kHz mono 16-bit PCM WAV file created by [writeWav16kMono] back into a [ShortArray].
     */
    fun readWav16kMono(file: File): ShortArray? {
        if (!file.exists() || file.length() <= 44L) return null
        return try {
            val allBytes = file.readBytes()
            val pcmOffset = 44
            val pcmByteCount = (allBytes.size - pcmOffset).coerceAtLeast(0)
            val sampleCount = pcmByteCount / 2
            val shorts = ShortArray(sampleCount)
            ByteBuffer.wrap(allBytes, pcmOffset, sampleCount * 2)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer()
                .get(shorts)
            shorts
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Saves a newly recorded raw PCM clip into internal storage and returns the created file.
     */
    fun saveRecordedClipWav(
        context: Context,
        pcm16: ShortArray,
        isRealHuman: Boolean,
        timestampMs: Long = System.currentTimeMillis()
    ): File {
        val prefix = if (isRealHuman) "real" else "fake"
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(timestampMs))
        val fileName = "${prefix}_${stamp}.wav"
        val file = File(clipsDir(context), fileName)
        writeWav16kMono(file, pcm16)
        return file
    }

    /**
     * Exports all stored Test Lab clips into:
     * - <externalFilesDir>/test_lab_export/clips/real/
     * - <externalFilesDir>/test_lab_export/clips/fake/
     * - <externalFilesDir>/test_lab_export/clips/scores_labels.csv
     * - <externalFilesDir>/test_lab_export/clips_export.zip
     */
    fun exportDataset(
        context: Context,
        clips: List<TestLabClip>
    ): TestLabExportOutcome {
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val exportRoot = File(baseDir, "test_lab_export")
        val clipsRoot = File(exportRoot, "clips")
        val realDir = File(clipsRoot, "real").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }
        val fakeDir = File(clipsRoot, "fake").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }

        val srcDir = clipsDir(context)
        var realCount = 0
        var fakeCount = 0
        val exportedFiles = mutableListOf<Pair<String, File>>()

        val csvBuilder = StringBuilder()
        csvBuilder.appendLine("file_name,folder,label,tool_or_phone,duration_sec,detector_score,rms_db,clipped,created_at")

        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)

        for (clip in clips) {
            val srcFile = if (clip.filePath.isNotBlank() && File(clip.filePath).exists()) {
                File(clip.filePath)
            } else {
                File(srcDir, clip.fileName)
            }
            val folderName = if (clip.isRealHuman) "real" else "fake"
            val targetDir = if (clip.isRealHuman) realDir else fakeDir
            val destFile = File(targetDir, clip.fileName)

            if (srcFile.exists()) {
                srcFile.copyTo(destFile, overwrite = true)
                exportedFiles.add("clips/$folderName/${clip.fileName}" to destFile)
                if (clip.isRealHuman) realCount++ else fakeCount++
            }

            val labelStr = if (clip.isRealHuman) "Real human" else "AI voice"
            val safeTool = clip.toolOrPhoneNote.replace("\"", "\"\"")
            val scoreStr = clip.detectorScore?.let { String.format(Locale.US, "%.4f", it) } ?: ""
            val durStr = clip.durationSec.toString()
            val rmsStr = String.format(Locale.US, "%.2f", clip.rmsDb)
            val dateStr = isoFmt.format(Date(clip.createdAt))

            csvBuilder.appendLine(
                "\"${clip.fileName}\",$folderName,\"$labelStr\",\"$safeTool\",$durStr,$scoreStr,$rmsStr,${clip.clipped},$dateStr"
            )
        }

        val csvFile = File(clipsRoot, "scores_labels.csv")
        csvFile.writeText(csvBuilder.toString(), Charsets.UTF_8)

        val zipFile = File(exportRoot, "clips_export.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("clips/scores_labels.csv"))
            csvFile.inputStream().use { it.copyTo(zos) }
            zos.closeEntry()

            for ((entryPath, file) in exportedFiles) {
                if (file.exists()) {
                    zos.putNextEntry(ZipEntry(entryPath))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }

        return TestLabExportOutcome(
            exportRootDirPath = clipsRoot.absolutePath,
            realDirPath = realDir.absolutePath,
            fakeDirPath = fakeDir.absolutePath,
            csvFilePath = csvFile.absolutePath,
            zipFilePath = zipFile.absolutePath,
            realExportedCount = realCount,
            fakeExportedCount = fakeCount
        )
    }
}
