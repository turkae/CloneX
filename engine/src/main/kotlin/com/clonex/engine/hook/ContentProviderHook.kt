package com.clonex.engine.hook

import android.os.Bundle
import com.clonex.engine.client.VClient
import com.clonex.engine.reflect.Refl
import java.lang.reflect.Method

/** IContentProvider proxy'si: paket/AttributionSource duzeltmesi ve Settings.Secure ANDROID_ID kalkani. */
object ContentProviderHook {
    fun wrapHolder(holder: Any) {
        val provider = Refl.get(holder, holder.javaClass, "provider") ?: return
        if (java.lang.reflect.Proxy.isProxyClass(provider.javaClass)) return
        val iface = Refl.clazz("android.content.IContentProvider") ?: return
        Refl.set(holder, holder.javaClass, "provider", ProxyFactory.create(iface, Handler(provider)))
    }

    /**
     * Klon baglandiktan sonra: onceden (sarmalanmadan) onbellege alinmis "settings" saglayicisini at,
     * boylece Settings.Secure ANDROID_ID sorgulari proxy'den gecer.
     */
    fun flushSettingsProvider() {
        resetSettingsCache()
        try {
            val at = com.clonex.engine.client.ActivityThreadRef.current()
            val map = Refl.get(at, com.clonex.engine.client.ActivityThreadRef.clazz, "mProviderMap") as? MutableMap<*, *> ?: return
            val it = map.entries.iterator()
            while (it.hasNext()) {
                val key = it.next().key ?: continue
                if (Refl.get(key, "authority") == "settings") it.remove()
            }
        } catch (_: Throwable) {}
    }

    /**
     * Surec acilisinda (kancalardan ONCE) onbellege alinmis TUM saglayicilari proxy ile sarar. Aksi halde
     * Settings.Global/System gibi cagrilar klon paket adini/AttributionSource'unu oldugu gibi sisteme gonderir ve
     * "Package <klon> does not belong to <uid>" SecurityException'i olusur (or. Activity.attach -> PhoneWindow).
     */
    fun wrapExistingProviders(): Int {
        var n = 0
        try {
            val at = com.clonex.engine.client.ActivityThreadRef.current()
            val map = Refl.get(at, com.clonex.engine.client.ActivityThreadRef.clazz, "mProviderMap") as? Map<*, *> ?: return 0
            val lock = Refl.get(at, com.clonex.engine.client.ActivityThreadRef.clazz, "mProviderMap") ?: return 0
            synchronized(lock) {
                for (rec in map.values.toList()) {
                    if (rec == null) continue
                    if (Refl.get(rec, "mLocalProvider") != null) continue       // klonun/ana uygulamanin kendi saglayicisi
                    val holder = Refl.get(rec, "mHolder") ?: continue
                    wrapHolder(holder)
                    val wrapped = Refl.get(holder, holder.javaClass, "provider") ?: continue
                    if (Refl.set(rec, "mProvider", wrapped)) n++
                }
            }
        } catch (_: Throwable) {}
        return n
    }

    /**
     * Settings.Global/System/Secure/Config: kendi statik ContentProviderHolder (sProviderHolder) ve
     * NameValueCache.mProviderHolder.mContentProvider referanslarini tutar; ActivityThread.mProviderMap'ten
     * bagimsizdir. Mevcut saglayiciyi proxy ile degistirir (null ise sifirlar: ilk erisimde AMS kancasindan gecer).
     */
    fun wrapSettingsHolders(): Int {
        var n = 0
        val iface = Refl.clazz("android.content.IContentProvider") ?: return 0
        for (name in listOf("Global", "System", "Secure", "Config")) {
            val cls = Refl.clazz("android.provider.Settings\$$name") ?: continue
            for (f in cls.declaredFields) {
                if (!java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                val v = try { f.isAccessible = true; f.get(null) } catch (_: Throwable) { null } ?: continue
                val holders = ArrayList<Any>()
                holders.add(v)
                Refl.get(v, v.javaClass, "mProviderHolder")?.let { holders.add(it) }
                for (h in holders) {
                    if (Refl.field(h.javaClass, "mContentProvider") == null) continue
                    synchronized(h) {
                        val cur = Refl.get(h, h.javaClass, "mContentProvider")
                        if (cur != null && !java.lang.reflect.Proxy.isProxyClass(cur.javaClass)) {
                            if (Refl.set(h, h.javaClass, "mContentProvider", ProxyFactory.create(iface, Handler(cur)))) n++
                        }
                    }
                }
            }
        }
        return n
    }

    /** Process basinda onbelleklenmis Settings saglayicisini sifirla ki proxy'den gecsin. */
    fun resetSettingsCache() {
        for (n in listOf("android.provider.Settings\$Secure", "android.provider.Settings\$Global",
                         "android.provider.Settings\$System", "android.provider.Settings\$Config")) {
            val c = Refl.clazz(n) ?: continue
            val holder = Refl.getStatic(c, "sProviderHolder") ?: continue
            Refl.set(holder, holder.javaClass, "mContentProvider", null)
        }
    }

    private class Handler(target: Any) : HookHandler(target) {
        override fun intercept(method: Method, args: Array<Any?>): Any? {
            if (method.name == "call") spoofSettings(args)?.let { return it }
            ArgFix.hostify(args)
            return forward(method, args)
        }

        private fun spoofSettings(args: Array<Any?>): Bundle? {
            val s = VClient.settings
            if (!VClient.isActive || !s.spoofAndroidId || s.androidId.isBlank()) return null
            val m = args.indexOfFirst { it == "GET_secure" }
            if (m < 0 || args.getOrNull(m + 1) != "android_id") return null
            return Bundle().apply { putString("value", s.androidId) }
        }
    }
}
