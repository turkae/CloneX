package com.clonex.engine.client

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import com.clonex.engine.VirtualCore
import com.clonex.engine.reflect.Refl

/**
 * Android 12+ (SDK >= 31): ContextImpl icindeki paket adlari ve AttributionSource ana uygulama paketine
 * eslenir; boylece ContentProvider, Toast, Audio, Bluetooth, Location vb. cagrilari
 * "package does not belong to uid" SecurityException'i vermez.
 * Klonun kendi gordugu getPackageName() DEGISMEZ (LoadedApk.mPackageName klon paketidir).
 */
object ContextFixer {
    fun implOf(ctx: Context?): Context? {
        var c: Context? = ctx
        var guard = 0
        while (c is ContextWrapper && guard++ < 16) {
            c = c.baseContext ?: return null
        }
        return c
    }

    fun fix(ctx: Context?) {
        val impl = implOf(ctx) ?: return
        val host = VirtualCore.hostPackage
        val cls = impl.javaClass
        Refl.set(impl, cls, "mBasePackageName", host)
        Refl.set(impl, cls, "mOpPackageName", host)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val old = Refl.get(impl, cls, "mAttributionSource")
            if (old != null) AttributionFixer.rebuild(old, host)?.let { Refl.set(impl, cls, "mAttributionSource", it) }
        }
    }
}

object AttributionFixer {
    private const val CLS = "android.content.AttributionSource"

    fun isAttributionSource(o: Any?): Boolean = o != null && o.javaClass.name == CLS

    /** Mevcut AttributionSource'tan paket adi `pkg` olan yeni bir kopya uretir; basarisizsa null. */
    fun rebuild(old: Any, pkg: String): Any? = try {
        val uid = Refl.call(old, "getUid") as Int
        val tag = Refl.call(old, "getAttributionTag") as String?
        val builderCls = Class.forName("$CLS\$Builder")
        val b = Refl.newInstance(builderCls, uid)
        Refl.call(b, "setPackageName", pkg)
        Refl.call(b, "setAttributionTag", tag)
        Refl.call(b, "build")
    } catch (_: Throwable) { null }
}
