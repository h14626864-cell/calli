package com.example.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * Production Modulate streaming client.
 *
 * One WebSocket is kept for the complete call. Raw 16 kHz mono PCM is streamed
 * continuously; Modulate buffers internally and returns 4-second analysis
 * windows as soon as they are ready. No generative-AI path is involved.
 *
 * Diagnostics (v4.1): every failure now names the exact stage that broke -
 * missing key, no data connection, DNS/TCP blocked, TLS rejected, HTTP status,
 * or an error frame sent by the server - instead of one generic message.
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
    val audioQualityIssue: String = "NONE",
    val awaitingFirstFrame: Boolean = false
)

sealed interface ModulateAnalysisOutcome {
    data class Success(val result: ModulateChunkResult) : ModulateAnalysisOutcome
    data class Unavailable(val reasonAr: String, val reasonEn: String) : ModulateAnalysisOutcome
}

class ModulateVoiceAnalyzer(private val context: Context) {
    companion object {
        private const val TAG = "ModulateVoiceAnalyzer"
        private const val HOST = "platform.modulate.ai"
        private const val PORT = 443
        private const val ENDPOINT = "wss://$HOST/api/velma-2-synthetic-voice-detection-streaming"
        private const val CONNECT_TIMEOUT_MS = 20_000L
        /** Per-address TCP timeout; short so a dead address fails over before the overall wait ends. */
        private const val TCP_CONNECT_TIMEOUT_MS = 4_000L
        private const val RESULT_TIMEOUT_MS = 9_000L
        /** How long one chunk waits for a frame before giving up for this chunk. */
        private const val FRAME_WAIT_MS = 2_000L
        private const val CONNECT_ATTEMPTS = 2
    }

    /**
     * OkHttp 4.10 tries addresses one by one, each with the full connect timeout. On networks with a
     * broken IPv6 route (common on home routers) the first AAAA address hangs for the whole timeout
     * while the IPv4 one would have worked. Putting IPv4 first avoids that.
     */
    private val ipv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            return all.filterIsInstance<Inet4Address>() + all.filterNot { it is Inet4Address }
        }
    }

    /**
     * The Modulate endpoint answers the WebSocket upgrade on HTTP/1.1 only. Left to negotiate
     * ALPN, OkHttp can land on h2 and the upgrade then never completes, so the call hangs until
     * the 20s timeout instead of failing fast. Pinning HTTP/1.1 makes the handshake behave like
     * the manual probe that worked.
     */
    private val client = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .dns(ipv4FirstDns)
        .connectTimeout(TCP_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val resultChannel = Channel<ModulateFrame>(Channel.UNLIMITED)
    private var socket: WebSocket? = null
    private var connected: CompletableDeferred<Unit>? = null
    private var sessionOpen = false
    @Volatile private var lastFailure: String = ""
    private var sessionAudioMs = 0L

    private data class ModulateFrame(
        val verdict: String,
        val confidence: Float,
        val startMs: Long,
        val endMs: Long
    )

    /** Last transport/server failure in plain text, for the in-app banner and logs. */
    fun lastFailureText(): String = lastFailure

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

    /** DNS + TCP reachability probe, so "no data" and "network blocks Modulate" are told apart. */
    private suspend fun probeTcp(host: String, port: Int): String? = withContext(Dispatchers.IO) {
        try {
            Socket().use { probe ->
                probe.connect(InetSocketAddress(host, port), 6_000)
            }
            null
        } catch (t: Throwable) {
            val detail = t.message ?: t.javaClass.simpleName
            "DNS/TCP to $host:$port failed ($detail)"
        }
    }

    /** Proxy mode keeps the real Modulate key on your server instead of inside the APK. */
    private fun proxyUrl(): String = BuildConfig.MODULATE_PROXY_URL.trim()

    /** Maps documented Modulate WebSocket close codes to plain text. */
    private fun describeCloseCode(code: Int, reason: String): String = when (code) {
        4001 -> "server: Modulate API key is missing or invalid"
        4003 -> "server: request not permitted"
        4004 -> "server: this API key has no access to the synthetic-voice model"
        4029 -> "server: Modulate credits are exhausted"
        4030 -> "server: concurrent connection limit reached"
        4031 -> "server: Modulate monthly usage limit reached"
        4002 -> "server: audio does not match the declared format"
        1003 -> "server: invalid connection parameters"
        1011 -> "server: Modulate internal error"
        else -> "WebSocket $code${if (reason.isBlank()) "" else ": $reason"}"
    }


    /**
     * Manual step-by-step probe, run only after a connect timeout. OkHttp silences event listeners
     * for WebSocket calls, so this does DNS, TCP, TLS and the HTTP upgrade by hand and reports
     * exactly which step fails or hangs. It never includes the URL or the API key in its output.
     */
    private suspend fun diagnoseConnect(url: String): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        val t0 = System.currentTimeMillis()
        fun el() = "${System.currentTimeMillis() - t0}ms"
        try {
            val uri = java.net.URI(url.replaceFirst("wss://", "https://").replaceFirst("ws://", "http://"))
            val host = uri.host
            val port = if (uri.port > 0) uri.port else 443
            val addrs = try {
                ipv4FirstDns.lookup(host)
            } catch (e: Exception) {
                return@withContext "DNS failed: ${e.javaClass.simpleName} ${e.message}"
            }
            sb.append("DNS ok (${addrs.joinToString { it.hostAddress ?: "?" }}) ${el()}; ")
            var raw: Socket? = null
            for (a in addrs) {
                val s = Socket()
                try {
                    s.connect(InetSocketAddress(a, port), 4_000)
                    raw = s
                    sb.append("TCP ok ${a.hostAddress} ${el()}; ")
                    break
                } catch (e: Exception) {
                    sb.append("TCP fail ${a.hostAddress} (${e.javaClass.simpleName}) ${el()}; ")
                    runCatching { s.close() }
                }
            }
            if (raw == null) return@withContext sb.toString()
            val factory = javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
            val ssl = factory.createSocket(raw, host, port, true) as javax.net.ssl.SSLSocket
            ssl.soTimeout = 5_000
            try {
                ssl.startHandshake()
                sb.append("TLS ok ${el()}; ")
            } catch (e: Exception) {
                sb.append("TLS fail ${e.javaClass.simpleName}: ${e.message} ${el()}")
                runCatching { ssl.close() }
                return@withContext sb.toString()
            }
            val path = (uri.rawPath.takeUnless { it.isNullOrEmpty() } ?: "/") +
                (uri.rawQuery?.let { "?$it" } ?: "")
            val req = "GET $path HTTP/1.1\r\nHost: $host\r\nUpgrade: websocket\r\n" +
                "Connection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
                "Sec-WebSocket-Version: 13\r\n\r\n"
            ssl.outputStream.write(req.toByteArray())
            ssl.outputStream.flush()
            val line = try {
                ssl.inputStream.bufferedReader().readLine()
            } catch (e: java.net.SocketTimeoutException) {
                "no reply in 5s"
            }
            sb.append("upgrade reply: $line ${el()}")
            runCatching { ssl.close() }
        } catch (e: Exception) {
            sb.append("diag error ${e.javaClass.simpleName}: ${e.message}")
        }
        sb.toString()
    }

    suspend fun startSession(): ModulateAnalysisOutcome? {
        if (sessionOpen) return null
        val proxy = proxyUrl()
        val key = BuildConfig.MODULATE_API_KEY.trim()
        if (key.isBlank() && proxy.isBlank()) {
            return ModulateAnalysisOutcome.Unavailable(
                "مفتاح Modulate غير مضبوط داخل التطبيق — أضفه في ملف .env وأعد بناء الـAPK",
                "Modulate API key is not configured in this build"
            )
        }
        if (!isNetworkAvailable()) {
            return ModulateAnalysisOutcome.Unavailable(
                "لا يوجد اتصال بيانات على الجهاز الآن — شغّل الواي فاي أو الداتا ثم أعد المحاولة",
                "No data connection on this device right now"
            )
        }
        val probeUri = runCatching { java.net.URI(if (proxy.isNotBlank()) proxy else ENDPOINT) }.getOrNull()
        val tcpIssue = probeTcp(
            probeUri?.host ?: HOST,
            probeUri?.port?.takeIf { it > 0 } ?: PORT
        )
        if (tcpIssue != null) {
            lastFailure = tcpIssue
            return ModulateAnalysisOutcome.Unavailable(
                "تعذر الوصول لخادم Modulate من شبكتك: $tcpIssue — جرّب شبكة أخرى أو أوقف الـVPN/الـPrivate DNS",
                "Cannot reach the Modulate server from this network: $tcpIssue"
            )
        }
        var lastOutcome: ModulateAnalysisOutcome? = null
        var attempt = 1
        while (attempt <= CONNECT_ATTEMPTS) {
            val outcome = connectOnce(key)
            if (outcome == null) return null
            lastOutcome = outcome
            attempt++
            if (attempt <= CONNECT_ATTEMPTS) {
                Log.w(TAG, "Modulate connect attempt failed, retrying: $lastFailure")
                delay(800L)
            }
        }
        return lastOutcome
    }

    /** One connection attempt. Returns null when the socket opened, or the failure to report. */
    private suspend fun connectOnce(key: String): ModulateAnalysisOutcome? {
        val opened = CompletableDeferred<Unit>()
        connected = opened
        val proxy = proxyUrl()
        val params = "audio_format=s16le&sample_rate=16000&num_channels=1"
        val url = if (proxy.isNotBlank()) {
            val token = java.net.URLEncoder.encode(BuildConfig.MODULATE_PROXY_TOKEN.trim(), "UTF-8")
            "$proxy?token=$token&$params"
        } else {
            "$ENDPOINT?api_key=${java.net.URLEncoder.encode(key, "UTF-8")}&$params"
        }
        socket = client.newWebSocket(
            Request.Builder().url(url).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    sessionOpen = true
                    sessionAudioMs = 0L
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
                    Log.e(TAG, "Modulate WebSocket failure: $lastFailure", t)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    if (code != 1000) lastFailure = describeCloseCode(code, reason)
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
                    val diag = diagnoseConnect(url)
                    lastFailure = "timeout: $diag"
                    Log.w(TAG, "Modulate connect timed out: $diag")
                    ModulateAnalysisOutcome.Unavailable(
                        "تعذر فتح اتصال Modulate خلال 20 ثانية — $diag",
                        "Could not open Modulate connection in 20s — $diag"
                    )
                }
        } catch (e: Exception) {
            val rejected = lastFailure.startsWith("401") || lastFailure.startsWith("403")
            val tlsFailure = lastFailure.contains("SSL", ignoreCase = true) ||
                lastFailure.contains("certificate", ignoreCase = true)
            val serverError = lastFailure.startsWith("server:")
            ModulateAnalysisOutcome.Unavailable(
                when {
                    rejected -> "مفتاح Modulate مرفوض ($lastFailure)"
                    serverError -> "خادم Modulate رفض الجلسة: ${lastFailure.removePrefix("server:").trim()}"
                    tlsFailure -> "فشل أمان الاتصال بخدمة Modulate (TLS/شهادة). تحقق من التاريخ والوقت، وVPN أو Private DNS، ثم أعد المحاولة. ($lastFailure)"
                    else -> "تعذر الاتصال بخدمة Modulate: $lastFailure"
                },
                when {
                    rejected -> "Modulate rejected the API key ($lastFailure)"
                    serverError -> "Modulate rejected the session: ${lastFailure.removePrefix("server:").trim()}"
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
        sessionAudioMs += bytes.size / 32L // 16 kHz * 2 bytes per sample

        // The server answers in cumulative windows and runs ~25 s behind the audio it
        // receives, so take every frame that is already waiting instead of demanding
        // exactly one frame per chunk. That demand was why the first chunk always
        // failed and the whole call was reported as "Modulate unavailable".
        val collected = ArrayList<ModulateFrame>()
        val deadline = System.currentTimeMillis() + FRAME_WAIT_MS
        while (true) {
            val ready = resultChannel.tryReceive().getOrNull()
            if (ready != null) {
                collected.add(ready)
                continue
            }
            if (collected.isNotEmpty()) break
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            val next = withTimeoutOrNull(minOf(remaining, 250L)) { resultChannel.receive() }
            if (next != null) collected.add(next)
        }

        val errorFrame = collected.firstOrNull { it.verdict.startsWith("error") }
        if (errorFrame != null) {
            val detail = errorFrame.verdict.removePrefix("error:").trim()
            val shown = if (detail.isBlank() || detail == "error") {
                lastFailure.ifBlank { "streaming error" }
            } else {
                detail
            }
            return ModulateAnalysisOutcome.Unavailable(
                "خادم Modulate أرجع خطأ: $shown",
                "Modulate server error: $shown"
            )
        }

        if (collected.isEmpty()) {
            // No verdict yet is not a failure. The server answers when it is ready and can
            // take much longer than one chunk, so keep the stream open and stay in the
            // "analyzing" state for as long as the call runs.
            return ModulateAnalysisOutcome.Success(
                ModulateChunkResult(
                    syntheticProbability = 0f,
                    audioQualityIssue = "SILENT",
                    awaitingFirstFrame = true
                )
            )
        }

        return ModulateAnalysisOutcome.Success(aggregateFrames(collected))
    }

    /**
     * Sends end-of-audio and waits for the verdicts the server still owes, so a call that
     * ends before the first frame arrives still gets its result. Returns null when nothing
     * usable came back. Does not close the socket; the caller does that.
     */
    suspend fun finishSession(maxWaitMs: Long = 15_000L): ModulateChunkResult? {
        if (!sessionOpen) return null
        socket?.send("")
        val collected = ArrayList<ModulateFrame>()
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (true) {
            val ready = resultChannel.tryReceive().getOrNull()
            if (ready != null) {
                collected.add(ready)
                continue
            }
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            val next = withTimeoutOrNull(minOf(remaining, 500L)) { resultChannel.receive() }
            if (next != null) {
                collected.add(next)
                continue
            }
            if (collected.isNotEmpty()) break
        }
        val usable = collected.filter { !it.verdict.startsWith("error") }
        if (usable.isEmpty()) return null
        return aggregateFrames(usable)
    }

    /** Frames are cumulative windows: the newest one is the current estimate. */
    private fun aggregateFrames(collected: List<ModulateFrame>): ModulateChunkResult {
        val newest = collected.last()
        val peakSynthetic = collected.maxOf { frame ->
            when (frame.verdict) {
                "synthetic" -> frame.confidence
                "non-synthetic" -> 1f - frame.confidence
                else -> 0f
            }
        }.coerceIn(0f, 0.99f)
        val synthetic = when (newest.verdict) {
            "synthetic" -> newest.confidence
            "non-synthetic" -> 1f - newest.confidence
            else -> peakSynthetic
        }.coerceIn(0f, 0.99f)
        val onlyNoContent = collected.all { it.verdict == "no-content" }
        val flagged = synthetic >= 0.5f || newest.verdict == "synthetic"
        val noteAr = if (flagged) {
            listOf("Modulate رصد مؤشرات صوت مولّد بالذكاء الاصطناعي (${(synthetic * 100).toInt()}%)")
        } else {
            emptyList()
        }
        val noteEn = if (flagged) {
            listOf("Modulate detected synthetic voice cues (${(synthetic * 100).toInt()}%)")
        } else {
            emptyList()
        }
        return ModulateChunkResult(
            syntheticProbability = synthetic,
            reasonsAr = noteAr,
            reasonsEn = noteEn,
            notesAr = noteAr,
            notesEn = noteEn,
            audioQualityIssue = if (onlyNoContent) "SILENT" else "NONE"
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
            val type = obj.optString("type")
            if (type == "error") {
                val message = obj.optString("error", "unknown error")
                lastFailure = "server: $message"
                Log.e(TAG, "Modulate server error frame: $message")
                resultChannel.trySend(ModulateFrame("error:$message", 0f, 0, 0))
                return
            }
            if (type != "frame") return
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
