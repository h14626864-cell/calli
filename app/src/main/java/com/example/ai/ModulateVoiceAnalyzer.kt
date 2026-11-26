package com.example.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Production Modulate streaming client.
 *
 * One WebSocket is kept for the complete call. Raw 16 kHz mono PCM is streamed
 * continuously; Modulate buffers internally and returns 4-second analysis
 * windows as soon as they are ready. No generative-AI path is involved.
 */
data class ModulateChunkResult(
    val syntheticProbability: Float,
    val scamProbability: Float = 0f,
    val transcript: String = "",
    val reasonsAr: List<String> = emptyList(),
    val reasonsEn: List<String> = emptyList(),
    val notesAr: List<String> = emptyList(),
    val notesEn: List<String> = emptyList(),
    val updatedSummary: String = "",
    val audioQualityIssue: String = "NONE"
)

sealed interface ModulateAnalysisOutcome {
    data class Success(val result: ModulateChunkResult) : ModulateAnalysisOutcome
    data class Unavailable(val reasonAr: String, val reasonEn: String) : ModulateAnalysisOutcome
}

class ModulateVoiceAnalyzer(private val context: Context) {
    companion object {
        private const val TAG = "ModulateVoiceAnalyzer"
        private const val ENDPOINT = "wss://platform.modulate.ai/api/velma-2-synthetic-voice-detection-streaming"
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val RESULT_TIMEOUT_MS = 9_000L
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val resultChannel = Channel<ModulateFrame>(Channel.UNLIMITED)
    private var socket: WebSocket? = null
    private var connected: CompletableDeferred<Unit>? = null
    private var sessionOpen = false
    @Volatile private var lastFailure: String = ""

    private data class ModulateFrame(
        val verdict: String,
        val confidence: Float,
        val startMs: Long,
        val endMs: Long
    )

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        // INTERNET is advertised by the transport; VALIDATED is stronger, but
        // some OEMs report it late after Wi-Fi connects. Let OkHttp report the
        // actual TLS/API error when a connection is attempted.
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    suspend fun startSession(): ModulateAnalysisOutcome? {
        if (sessionOpen) return null
        val key = BuildConfig.MODULATE_API_KEY.trim()
        if (key.isBlank()) {
            return ModulateAnalysisOutcome.Unavailable(
                "مفتاح Modulate غير مضبوط — أضفه في إعدادات البناء",
                "Modulate API key is not configured"
            )
        }
        if (!isNetworkAvailable()) {
            return ModulateAnalysisOutcome.Unavailable(
                "لا يوجد اتصال بالإنترنت — لا يمكن تشغيل تحليل Modulate",
                "No internet connection for Modulate analysis"
            )
        }
        val opened = CompletableDeferred<Unit>()
        connected = opened
        val url = "$ENDPOINT?api_key=${java.net.URLEncoder.encode(key, "UTF-8")}" +
            "&audio_format=s16le&sample_rate=16000&num_channels=1"
        socket = client.newWebSocket(
            Request.Builder().url(url).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    sessionOpen = true
                    opened.complete(Unit)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    parseMessage(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    lastFailure = "${response?.code ?: ""} ${t.javaClass.simpleName}: ${t.message ?: ""}".trim()
                    if (!opened.isCompleted) opened.completeExceptionally(t)
                    resultChannel.trySend(ModulateFrame("error", 0f, 0, 0))
                    sessionOpen = false
                    Log.e(TAG, "Modulate WebSocket failure", t)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    lastFailure = "WebSocket $code${if (reason.isBlank()) "" else ": $reason"}"
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    sessionOpen = false
                }
            }
        )
        return try {
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) { opened.await() }
                ?.let { null }
                ?: run {
                    socket?.cancel()
                    ModulateAnalysisOutcome.Unavailable(
                        "تعذر فتح اتصال Modulate (لا يوجد رد خلال 20 ثانية — تحقق من الإنترنت)",
                        "Could not open Modulate connection (no response in 20s)"
                    )
                }
        } catch (e: Exception) {
            val rejected = lastFailure.startsWith("401") || lastFailure.startsWith("403")
            val tlsFailure = lastFailure.contains("SSL", ignoreCase = true) ||
                lastFailure.contains("certificate", ignoreCase = true)
            ModulateAnalysisOutcome.Unavailable(
                when {
                    rejected -> "مفتاح Modulate مرفوض ($lastFailure)"
                    tlsFailure -> "فشل أمان الاتصال بخدمة Modulate (TLS/شهادة). تحقق من التاريخ والوقت، وVPN أو Private DNS، ثم أعد المحاولة. ($lastFailure)"
                    else -> "تعذر الاتصال بخدمة Modulate: $lastFailure"
                },
                when {
                    rejected -> "Modulate rejected the API key ($lastFailure)"
                    tlsFailure -> "Secure TLS connection to Modulate failed. Check date/time, VPN or Private DNS, then retry. ($lastFailure)"
                    else -> "Modulate connection failed: $lastFailure"
                }
            )
        }
    }

    suspend fun analyzeRawChunk(rawPcm16: ShortArray, sampleRate: Int): ModulateAnalysisOutcome {
        if (sampleRate != 16000) {
            return ModulateAnalysisOutcome.Unavailable(
                "صيغة الصوت يجب أن تكون 16 كيلوهرتز",
                "Audio must be 16 kHz mono PCM"
            )
        }
        if (!sessionOpen) {
            val startup = startSession()
            if (startup != null) return startup
        }
        val bytes = ByteArray(rawPcm16.size * 2)
        rawPcm16.forEachIndexed { index, sample ->
            bytes[index * 2] = (sample.toInt() and 0xff).toByte()
            bytes[index * 2 + 1] = (sample.toInt() shr 8 and 0xff).toByte()
        }
        if (socket?.send(ByteString.of(*bytes)) != true) {
            return ModulateAnalysisOutcome.Unavailable(
                "انقطع اتصال Modulate",
                "Modulate stream is disconnected"
            )
        }
        val frame = withTimeoutOrNull(RESULT_TIMEOUT_MS) { resultChannel.receive() }
            ?: return ModulateAnalysisOutcome.Unavailable(
                "لم تصل نتيجة Modulate في الوقت المتوقع",
                "Modulate analysis timed out"
            )
        if (frame.verdict == "error") {
            return ModulateAnalysisOutcome.Unavailable(
                "حدث خطأ في تحليل Modulate",
                "Modulate returned a streaming error"
            )
        }
        val synthetic = when (frame.verdict) {
            "synthetic" -> frame.confidence
            "non-synthetic" -> 1f - frame.confidence
            else -> 0f
        }.coerceIn(0f, 0.99f)
        val noteAr = if (frame.verdict == "synthetic") listOf("Modulate رصد مؤشرات صوت مولّد بالذكاء الاصطناعي (${(synthetic * 100).toInt()}%)") else emptyList()
        val noteEn = if (frame.verdict == "synthetic") listOf("Modulate detected synthetic voice cues (${(synthetic * 100).toInt()}%)") else emptyList()
        return ModulateAnalysisOutcome.Success(
            ModulateChunkResult(
                syntheticProbability = synthetic,
                reasonsAr = noteAr,
                reasonsEn = noteEn,
                notesAr = noteAr,
                notesEn = noteEn,
                audioQualityIssue = if (frame.verdict == "no-content") "SILENT" else "NONE"
            )
        )
    }

    fun stopSession() {
        if (sessionOpen) socket?.send("")
        socket?.close(1000, "call ended")
        socket = null
        sessionOpen = false
        connected = null
        while (resultChannel.tryReceive().isSuccess) { }
    }

    private fun parseMessage(text: String) {
        try {
            val obj = JSONObject(text)
            if (obj.optString("type") != "frame") return
            val frame = obj.optJSONObject("frame") ?: return
            resultChannel.trySend(
                ModulateFrame(
                    verdict = frame.optString("verdict", "no-content"),
                    confidence = frame.optDouble("confidence", 0.0).toFloat().coerceIn(0f, 1f),
                    startMs = frame.optLong("start_time_ms", 0),
                    endMs = frame.optLong("end_time_ms", 0)
                )
            )
        } catch (e: Exception) {
            Log.w(TAG, "Invalid Modulate message", e)
        }
    }
}
