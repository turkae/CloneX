package com.clonex.engine.client

import android.util.Log
import com.clonex.engine.hook.ActivityManagerHook
import com.clonex.engine.hook.PackageManagerHook
import com.clonex.engine.hook.SystemServiceHooks

/** Sanal surecte tum kancalari (hata yalitimli) kurar. */
object HookInstaller {
    private const val TAG = "HookInstaller"
    @Volatile private var done = false
    val failures = ArrayList<String>()

    @Synchronized
    fun installAll() {
        if (done) return
        done = true
        step("ActivityThread.mH") { ActivityThreadHook.install() }
        step("Instrumentation") { VInstrumentation.install() }
        step("IActivityManager/IActivityTaskManager") { ActivityManagerHook.install() }
        step("IPackageManager") { PackageManagerHook.install() }
        step("IWindowSession") { com.clonex.engine.hook.WindowSessionHook.install() }
        step("Sistem servisleri") { SystemServiceHooks.installAll() }
    }

    private inline fun step(name: String, block: () -> Unit) {
        try { block() } catch (t: Throwable) {
            failures.add("$name: ${t.javaClass.simpleName} ${t.message}")
            Log.e(TAG, "$name kurulamadi", t)
        }
    }
}
