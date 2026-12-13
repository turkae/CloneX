package com.clonex.engine.hook

import android.view.WindowManager
import com.clonex.engine.VirtualCore
import com.clonex.engine.client.VClient
import com.clonex.engine.reflect.Refl
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * Pencere oturumunu (IWindowSession) sarar: Toast/Dialog penceresi LayoutParams.packageName
 * klon paketini tasir; WMS "Package X not in UID" diyerek reddeder. Ana paket adina cevrilir.
 */
object WindowSessionHook {
    fun install() {
        val wmg = Refl.clazz("android.view.WindowManagerGlobal") ?: return
        val session = Refl.call(null, wmg, "getWindowSession") ?: return
        if (Proxy.isProxyClass(session.javaClass)) return
        val iface = Refl.clazz("android.view.IWindowSession") ?: return
        val proxy = Proxy.newProxyInstance(iface.classLoader, arrayOf(iface), InvocationHandler { _, m, a ->
            val args = a ?: arrayOfNulls<Any?>(0)
            try {
                val guest = VClient.pkg
                if (guest != null && VClient.isActive) {
                    val host = VirtualCore.hostPackage
                    for (x in args) {
                        if (x is WindowManager.LayoutParams && x.packageName == guest) x.packageName = host
                    }
                }
            } catch (_: Throwable) {}
            try {
                m.invoke(session, *args)
            } catch (e: InvocationTargetException) { throw e.targetException }
        })
        Refl.set(null, wmg, "sWindowSession", proxy)
    }
}
