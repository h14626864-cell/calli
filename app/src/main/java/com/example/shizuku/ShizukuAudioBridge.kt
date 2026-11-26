package com.example.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.InputStream

/**
 * App-side access to the Shizuku far-end call audio stream.
 * Without Shizuku, callers fall back to the microphone/speakerphone path.
 */
object ShizukuAudioBridge {
    private const val TAG = "ShizukuAudioBridge"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val DOWNLOAD_URL = "https://shizuku.rikka.app/download/"
    private const val PERMISSION_REQUEST_CODE = 7311

    enum class Readiness { UNSUPPORTED, NOT_INSTALLED, NOT_RUNNING, NEEDS_PERMISSION, READY }

    class FarEndStream(val input: InputStream, val label: String) {
        fun close() {
            try { input.close() } catch (_: Throwable) {}
            try { service?.stopCapture() } catch (_: Throwable) {}
        }
    }

    private val _readiness = MutableStateFlow(Readiness.NOT_RUNNING)
    val readinessFlow: StateFlow<Readiness> = _readiness

    @Volatile private var service: IAudioCaptureService? = null
    @Volatile private var pendingBind: CompletableDeferred<IAudioCaptureService?>? = null
    @Volatile var lastError: String = ""
        private set
    private var listenersRegistered = false
    private var appContext: Context? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = if (binder != null && binder.pingBinder()) IAudioCaptureService.Stub.asInterface(binder) else null
            service = svc
            pendingBind?.complete(svc)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (listenersRegistered) return
        listenersRegistered = true
        try {
            Shizuku.addBinderReceivedListenerSticky { refresh() }
            Shizuku.addBinderDeadListener {
                service = null
                refresh()
            }
            Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku listeners failed", t)
        }
        refresh()
    }

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (_: Throwable) {
        false
    }

    fun refresh(): Readiness {
        val ctx = appContext ?: return _readiness.value
        val r = readiness(ctx)
        _readiness.value = r
        return r
    }

    fun readiness(context: Context): Readiness {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Readiness.UNSUPPORTED
        val running = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        if (!running) return if (isInstalled(context)) Readiness.NOT_RUNNING else Readiness.NOT_INSTALLED
        return try {
            when {
                Shizuku.isPreV11() -> Readiness.UNSUPPORTED
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> Readiness.READY
                else -> Readiness.NEEDS_PERMISSION
            }
        } catch (_: Throwable) {
            Readiness.NOT_RUNNING
        }
    }

    fun requestPermission() {
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        } catch (t: Throwable) {
            Log.w(TAG, "requestPermission failed", t)
        }
    }

    /** One-tap setup entry point: open Shizuku when installed, otherwise its official page. */
    fun openSetup(context: Context) {
        val ctx = context.applicationContext
        try {
            val intent = if (isInstalled(ctx)) {
                ctx.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                    ?: android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(DOWNLOAD_URL))
            } else {
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(DOWNLOAD_URL))
            }
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not open Shizuku setup", t)
        }
    }

    /** Android still requires the user to enable and pair Wireless debugging manually. */
    fun openWirelessDebugging(context: Context) {
        try {
            context.startActivity(
                android.content.Intent(Settings.ACTION_WIRELESS_SETTINGS)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Could not open wireless debugging settings", t)
        }
    }

    /** Opens the far-end stream, or returns null (reason in [lastError]) so the caller can use the mic. */
    suspend fun openFarEndStream(context: Context): FarEndStream? = withContext(Dispatchers.IO) {
        appContext = context.applicationContext
        if (readiness(context) != Readiness.READY) {
            lastError = "Shizuku not ready"
            return@withContext null
        }
        val svc = service ?: bind(context) ?: run {
            lastError = "Could not start Shizuku service"
            return@withContext null
        }
        try {
            val pfd: ParcelFileDescriptor = svc.startCapture()
            lastError = ""
            FarEndStream(ParcelFileDescriptor.AutoCloseInputStream(pfd), svc.status)
        } catch (t: Throwable) {
            lastError = "${t.javaClass.simpleName}: ${t.message}"
            Log.w(TAG, "startCapture failed: $lastError")
            null
        }
    }

    fun stopCapture() {
        try { service?.stopCapture() } catch (_: Throwable) {}
    }

    private suspend fun bind(context: Context): IAudioCaptureService? {
        val deferred = CompletableDeferred<IAudioCaptureService?>()
        pendingBind = deferred
        val version = try {
            (context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime / 1000L).toInt()
        } catch (_: Throwable) {
            1
        }
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, AudioCaptureUserService::class.java.name)
        ).daemon(false).processNameSuffix("audio").debuggable(false).version(version)
        try {
            Shizuku.bindUserService(args, connection)
        } catch (t: Throwable) {
            lastError = "bindUserService: ${t.message}"
            return null
        }
        return withTimeoutOrNull(8_000L) { deferred.await() }
    }
}
