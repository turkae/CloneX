package com.clonex.engine.client

import android.os.Build
import com.clonex.engine.core.CloneSettings
import com.clonex.engine.reflect.Refl

/** Cihaz marka/model kimligi (Device Profile Spoofer). Yalnizca sanal surecte, ilgili klon icin uygulanir. */
object Spoofer {
    fun applyBuild(s: CloneSettings) {
        if (!s.spoofDevice) return
        val b = Build::class.java
        setStatic(b, "BRAND", s.deviceBrand)
        setStatic(b, "MANUFACTURER", s.deviceManufacturer)
        setStatic(b, "MODEL", s.deviceModel)
        setStatic(b, "DEVICE", s.deviceName)
        setStatic(b, "PRODUCT", s.deviceName)
        setStatic(b, "BOARD", s.deviceName)
        setStatic(b, "HARDWARE", s.deviceName)
        setStatic(b, "FINGERPRINT", "${s.deviceBrand}/${s.deviceName}/${s.deviceName}:${Build.VERSION.RELEASE}/${Build.ID}/${Build.VERSION.INCREMENTAL}:user/release-keys")
    }

    private fun setStatic(c: Class<*>, name: String, value: String) {
        try { Refl.field(c, name)?.set(null, value) } catch (_: Throwable) {}
    }
}
