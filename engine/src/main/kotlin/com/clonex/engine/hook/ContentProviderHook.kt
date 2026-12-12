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

    /** Process basinda onbelleklenmis Settings saglayicisini sifirla ki proxy'den gecsin. */
    fun resetSettingsCache() {
        for (n in listOf("android.provider.Settings\$Secure")) {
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
            if (!VClient.isBound || !s.spoofAndroidId || s.androidId.isBlank()) return null
            val m = args.indexOfFirst { it == "GET_secure" }
            if (m < 0 || args.getOrNull(m + 1) != "android_id") return null
            return Bundle().apply { putString("value", s.androidId) }
        }
    }
}
