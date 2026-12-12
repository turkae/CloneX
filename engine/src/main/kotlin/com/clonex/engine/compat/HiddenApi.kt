package com.clonex.engine.compat

import android.os.Build
import org.lsposed.hiddenapibypass.HiddenApiBypass

/** Android 9+ gizli API kisitlamasini kaldirir. Application.attachBaseContext icinde en erken asamada cagrilmalidir. */
object HiddenApi {
    @Volatile private var done = false

    @Synchronized
    fun init(): Boolean {
        if (done) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) { done = true; return true }
        done = try {
            HiddenApiBypass.addHiddenApiExemptions("L")
        } catch (_: Throwable) {
            false
        }
        return done
    }

    val isReady: Boolean get() = done
}
