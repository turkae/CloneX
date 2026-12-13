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
    /**
     * Klonun AutofillManager'ini devre disi birakir (mService = null => hasAutofillFeature() false).
     * Sistemdeki autofill servisi klonun etkinlik bilesenini tanimaz; AutofillManager.startSessionLocked ana is parcacigini
     * SyncResultReceiver ile 5 sn'ye kadar bloke edip her metin alani odaginda ANR uretir. Klonda autofill zaten calisamaz.
     */
    fun disableAutofill(ctx: Context?) {
        try {
            val c = ctx ?: return
            val am = c.getSystemService(android.view.autofill.AutofillManager::class.java) ?: return
            val f = Refl.field(android.view.autofill.AutofillManager::class.java, "mService") ?: return
            if (f.get(am) != null) f.set(am, null)
        } catch (_: Throwable) {}
    }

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

/**
 * Etkinlik ContextImpl'i Activity.attach/PhoneWindow'dan ONCE olusur (performLaunchActivity ->
 * createBaseContextForActivity); Instrumentation.callActivityOnCreate cok gec kalir. Bu yuzden etkinlik
 * baslatilirken (mH EXECUTE_TRANSACTION) klon LoadedApk.mPackageName kisa sure ANA paket yapilir: ContextImpl
 * yapicisi mBasePackageName / mOpPackageName / mAttributionSource'u buradan turetir. Instrumentation.newActivity
 * (ContextImpl'den hemen sonra, attach'ten once) ad klon paketine geri doner; getPackageName() klonu gorur.
 * Turetilmis baglamlar (createConfigurationContext vb.) container'dan miras aldigi icin ana paketi korur.
 */
object ContextWindow {
    @Volatile private var open = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun begin() {
        val apk = VClient.loadedApk ?: return
        val guest = VClient.pkg ?: return
        if (!Refl.set(apk, apk.javaClass, "mPackageName", VirtualCore.hostPackage)) return
        open = true
        // Guvenlik agi: performLaunchActivity newActivity'ye ulasamadan patlarsa bu mesaj bitince adi geri yukle.
        main.post { end() }
        @Suppress("UNUSED_VARIABLE") val unused = guest
    }

    fun end() {
        if (!open) return
        open = false
        val apk = VClient.loadedApk ?: return
        val guest = VClient.pkg ?: return
        Refl.set(apk, apk.javaClass, "mPackageName", guest)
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
        // Zincirdeki sonraki kaynak (mNext) korunur; o da klon paketini tasiyorsa duzeltilir.
        val next = try { Refl.call(old, "getNext") } catch (_: Throwable) { null }
        if (next != null) {
            val np = try { Refl.call(next, "getPackageName") as String? } catch (_: Throwable) { null }
            val fixed = if (np == com.clonex.engine.client.VClient.pkg) rebuild(next, pkg) ?: next else next
            try { Refl.call(b, "setNext", fixed) } catch (_: Throwable) {}
        }
        Refl.call(b, "build")
    } catch (_: Throwable) { null }
}
