@file:Suppress("PrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi", "DiscouragedPrivateApi")

package com.example.shizuku

import android.app.Application
import android.app.Instrumentation
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process

/*
 * The approach below (a fake "com.android.shell" Context inside a bare app_process) follows
 * scrcpy's server code (Genymobile/scrcpy, Apache License 2.0).
 */

/** Context that pretends to be the Android shell package, used to open AudioRecord from the shell uid. */
internal class ShellContext(base: Context?) : ContextWrapper(base) {
    override fun getPackageName(): String = ShellEnv.PACKAGE_NAME

    // Hidden in the public SDK; it still overrides Context#getOpPackageName at runtime.
    override fun getOpPackageName(): String = ShellEnv.PACKAGE_NAME

    override fun getAttributionSource(): AttributionSource {
        val builder = AttributionSource.Builder(Process.SHELL_UID)
        builder.setPackageName(ShellEnv.PACKAGE_NAME)
        return builder.build()
    }

    override fun getApplicationContext(): Context = this

    override fun createPackageContext(packageName: String?, flags: Int): Context = this
}

internal object ShellEnv {
    const val PACKAGE_NAME = "com.android.shell"

    private var ready = false
    private var activityThread: Any? = null
    private var activityThreadClass: Class<*>? = null
    private var fakeContext: ShellContext? = null

    @Synchronized
    fun ensureReady() {
        if (ready) return
        val atClass = Class.forName("android.app.ActivityThread")
        activityThreadClass = atClass
        val current = atClass.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }
        var at = current.get(null)
        if (at == null) {
            val ctor = atClass.getDeclaredConstructor().apply { isAccessible = true }
            at = ctor.newInstance()
            current.set(null, at)
            atClass.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(at, true)
        }
        activityThread = at
        if (Build.VERSION.SDK_INT >= 31) fillConfigurationController()
        fillAppInfo()
        fillAppContext()
        ready = true
    }

    @Synchronized
    fun context(): Context {
        ensureReady()
        return fakeContext ?: ShellContext(systemContext()).also { fakeContext = it }
    }

    private fun systemContext(): Context? = try {
        activityThreadClass!!.getDeclaredMethod("getSystemContext").invoke(activityThread) as Context
    } catch (_: Throwable) {
        null
    }

    private fun fillConfigurationController() {
        try {
            val ccClass = Class.forName("android.app.ConfigurationController")
            val atInternal = Class.forName("android.app.ActivityThreadInternal")
            val ctor = ccClass.getDeclaredConstructor(atInternal).apply { isAccessible = true }
            val cc = ctor.newInstance(activityThread)
            activityThreadClass!!.getDeclaredField("mConfigurationController")
                .apply { isAccessible = true }.set(activityThread, cc)
        } catch (_: Throwable) {
            // workaround only
        }
    }

    private fun fillAppInfo() {
        try {
            val bindDataClass = Class.forName("android.app.ActivityThread\$AppBindData")
            val ctor = bindDataClass.getDeclaredConstructor().apply { isAccessible = true }
            val bindData = ctor.newInstance()
            val info = ApplicationInfo().apply { packageName = PACKAGE_NAME }
            bindDataClass.getDeclaredField("appInfo").apply { isAccessible = true }.set(bindData, info)
            activityThreadClass!!.getDeclaredField("mBoundApplication")
                .apply { isAccessible = true }.set(activityThread, bindData)
        } catch (_: Throwable) {
            // workaround only
        }
    }

    private fun fillAppContext() {
        try {
            val ctx = fakeContext ?: ShellContext(systemContext()).also { fakeContext = it }
            val app = Instrumentation.newApplication(Application::class.java, ctx)
            activityThreadClass!!.getDeclaredField("mInitialApplication")
                .apply { isAccessible = true }.set(activityThread, app)
        } catch (_: Throwable) {
            // workaround only
        }
    }
}
