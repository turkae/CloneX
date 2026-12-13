package com.clonex.engine.hook

import android.os.IBinder
import com.clonex.engine.client.AttributionFixer
import com.clonex.engine.VirtualCore
import com.clonex.engine.client.VClient
import com.clonex.engine.reflect.Refl
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/** Dinamik proxy tabanli sistem servisi kancasi icin taban sinif. */
abstract class HookHandler(protected val target: Any) : InvocationHandler {
    final override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
        val a: Array<Any?> = if (args == null) arrayOfNulls(0) else arrayOf(*args)
        return try {
            val r = intercept(method, a)
            // Dönüş tipi uyuşmazlığı (ör. Android 17 PackageInfoList) hedef süreci çökertmesin: gerçek sonuca dön.
            val rt = method.returnType
            if (r != null && rt != Void.TYPE && !Refl.box(rt).isInstance(r)) {
                com.clonex.engine.diag.CrashReports.warn("Kanca dönüş tipi uyuşmadı: ${method.name} beklenen=${rt.name} gelen=${r.javaClass.name}; gerçek sonuç kullanıldı")
                forward(method, a)
            } else r
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }

    /** Varsayilan: klon paket adlarini ana paketle degistirip hedefe ilet. */
    protected open fun intercept(method: Method, args: Array<Any?>): Any? {
        ArgFix.hostify(args)
        return forward(method, args)
    }

    /** Binder'a giden HER cagri: klon paket adi / AttributionSource ana paketle degistirilir (idempotent, merkezi filtre). */
    protected fun forward(method: Method, args: Array<Any?>): Any? {
        ArgFix.hostify(args)
        return try { method.invoke(target, *args) } catch (e: InvocationTargetException) { throw e.targetException }
    }
}

object ArgFix {
    /** Argumanlardaki klon paket adi / AttributionSource'u ana uygulama paketine cevirir. */
    fun hostify(args: Array<Any?>) {
        val guest = VClient.pkg ?: return
        val host = VirtualCore.hostPackage
        for (i in args.indices) {
            val a = args[i]
            if (a is String) {
                if (a == guest) args[i] = host
            } else if (a is Array<*> && a.isArrayOf<String>()) {
                if (a.any { it == guest }) {
                    @Suppress("UNCHECKED_CAST")
                    args[i] = (a as Array<String?>).map { if (it == guest) host else it }.toTypedArray()
                }
            } else if (AttributionFixer.isAttributionSource(a)) {
                val pkg = try { Refl.call(a!!, "getPackageName") as String? } catch (_: Throwable) { null }
                if (pkg == guest || pkg == null) AttributionFixer.rebuild(a!!, host)?.let { args[i] = it }
            }
        }
    }
}

object ProxyFactory {
    fun create(iface: Class<*>, handler: InvocationHandler): Any =
        Proxy.newProxyInstance(iface.classLoader, arrayOf(iface), handler)
}

/** ServiceManager.sCache uzerinden bir sistem servisinin IBinder'ini proxy ile degistirir. */
object BinderHook {
    private val serviceManager: Class<*>? by lazy { Refl.clazz("android.os.ServiceManager") }

    fun originalBinder(name: String): IBinder? = try {
        Refl.call(null, serviceManager!!, "getService", name) as IBinder?
    } catch (_: Throwable) { null }

    /**
     * @param iface    AIDL arayuz sinifi (or. android.app.INotificationManager)
     * @param factory  gercek arayuz nesnesinden kanca isleyicisi uretir
     * @return sarilmis arayuz nesnesi (yoksa null)
     */
    fun install(name: String, ifaceName: String, factory: (Any) -> HookHandler): Any? {
        val sm = serviceManager ?: return null
        val iface = Refl.clazz(ifaceName) ?: return null
        val stub = Refl.clazz("$ifaceName\$Stub") ?: return null
        val original = originalBinder(name) ?: return null
        val real = try { Refl.call(null, stub, "asInterface", original) } catch (_: Throwable) { null } ?: return null
        val hooked = ProxyFactory.create(iface, factory(real))
        val binderProxy = Proxy.newProxyInstance(IBinder::class.java.classLoader, arrayOf(IBinder::class.java)) { _, m, a ->
            val args = a ?: arrayOfNulls<Any?>(0)
            when (m.name) {
                "queryLocalInterface" -> hooked
                else -> try { m.invoke(original, *args) } catch (e: InvocationTargetException) { throw e.targetException }
            }
        } as IBinder
        @Suppress("UNCHECKED_CAST")
        val cache = Refl.getStatic(sm, "sCache") as? MutableMap<String, IBinder>
        cache?.put(name, binderProxy)
        return hooked
    }
}
