package com.clonex.engine.client

import android.os.Build
import com.clonex.engine.core.CloneSettings
import com.clonex.engine.reflect.Refl

/** Cihaz marka/model kimligi (Device Profile Spoofer). Yalnizca sanal surecte, ilgili klon icin uygulanir. */
object Spoofer {
    /** Uygulanan degerleri geri okuyup dogrular; rapor metni dondurur. */
    fun applyBuild(s: CloneSettings): String {
        val id = if (s.spoofAndroidId) "ANDROID_ID=${s.androidId.take(4)}…" else "ANDROID_ID gerçek"
        if (!s.spoofDevice) return "$id · cihaz gerçek"
        val b = Build::class.java
        setStatic(b, "BRAND", s.deviceBrand)
        setStatic(b, "MANUFACTURER", s.deviceManufacturer)
        setStatic(b, "MODEL", s.deviceModel)
        setStatic(b, "DEVICE", s.deviceName)
        setStatic(b, "PRODUCT", s.deviceName)
        setStatic(b, "BOARD", s.deviceName)
        setStatic(b, "HARDWARE", s.deviceName)
        setStatic(b, "FINGERPRINT", "${s.deviceBrand}/${s.deviceName}/${s.deviceName}:${Build.VERSION.RELEASE}/${Build.ID}/${Build.VERSION.INCREMENTAL}:user/release-keys")
        val ok = Build.MODEL == s.deviceModel && Build.BRAND == s.deviceBrand
        return "$id · cihaz ${s.deviceBrand} ${s.deviceModel} ${if (ok) "uygulandı" else "UYGULANAMADI (Build alanları salt-okunur)"}"
    }

    private fun setStatic(c: Class<*>, name: String, value: String) {
        try { Refl.field(c, name)?.set(null, value) } catch (_: Throwable) {}
    }
}
