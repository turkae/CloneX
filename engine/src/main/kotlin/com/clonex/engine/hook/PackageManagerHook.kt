package com.clonex.engine.hook

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Process
import android.util.Log
import com.clonex.engine.VirtualCore
import com.clonex.engine.client.ActivityThreadRef
import com.clonex.engine.client.VClient
import com.clonex.engine.reflect.Refl
import java.lang.reflect.Method

/**
 * IPackageManager proxy'si: klonun PackageInfo / ApplicationInfo / ActivityInfo / ServiceInfo / ProviderInfo /
 * imza sorgulari sanal kayit defterinden (VPackageManager) cevaplanir.
 */
object PackageManagerHook {
    private const val TAG = "PmHook"

    fun install() {
        val at = ActivityThreadRef.current()
        val iface = Refl.clazz("android.content.pm.IPackageManager") ?: return
        val current = Refl.call(null, ActivityThreadRef.clazz, "getPackageManager") ?: return
        if (java.lang.reflect.Proxy.isProxyClass(current.javaClass)) return
        val proxy = ProxyFactory.create(iface, PmHandler(current))
        Refl.set(null, ActivityThreadRef.clazz, "sPackageManager", proxy)
        // Mevcut ApplicationPackageManager ornekleri
        try {
            val base = VirtualCore.context
            val pm = base.packageManager
            Refl.set(pm, pm.javaClass, "mPM", proxy)
        } catch (t: Throwable) { Log.w(TAG, "mPM", t) }
        ContentProviderHook.resetSettingsCache()
    }

    private class PmHandler(target: Any) : HookHandler(target) {
        private val vpm get() = VirtualCore.vpm
        private val slot get() = VClient.slot

        private fun isVirtual(pkg: String?): Boolean =
            pkg != null && VClient.isActive && (pkg == VClient.pkg || vpm.isInstalled(pkg, slot))   // bagli klon: disk erisimi yok
        private fun flagsOf(args: Array<Any?>, i: Int) = (args.getOrNull(i) as? Number)?.toInt() ?: 0

        override fun intercept(method: Method, args: Array<Any?>): Any? {
            if (!VClient.isActive) { return forward(method, args) }
            val n = method.name
            try {
                when (n) {
                    "getPackageInfo", "getPackageInfoVersioned" -> {
                        val pkg = args.getOrNull(0) as? String
                        if (isVirtual(pkg)) return vpm.packageInfo(pkg!!, slot, flagsOf(args, 1))
                    }
                    "getApplicationInfo" -> {
                        val pkg = args.getOrNull(0) as? String
                        if (isVirtual(pkg)) return vpm.applicationInfo(pkg!!, slot)
                    }
                    "getActivityInfo" -> componentArg(args)?.let { if (isVirtual(it.packageName)) return vpm.activityInfo(it, slot) }
                    "getReceiverInfo" -> componentArg(args)?.let { if (isVirtual(it.packageName)) return vpm.receiverInfo(it, slot) }
                    "getServiceInfo" -> componentArg(args)?.let { if (isVirtual(it.packageName)) return vpm.serviceInfo(it, slot) }
                    "getProviderInfo" -> componentArg(args)?.let { if (isVirtual(it.packageName)) return vpm.providerInfo(it, slot) }
                    "resolveContentProvider" -> (args.getOrNull(0) as? String)?.let { vpm.resolveProvider(it, slot)?.let { p -> return p } }
                    "getPackageUid" -> if (isVirtual(args.getOrNull(0) as? String)) return Process.myUid()
                    "getPackagesForUid" -> if (args.getOrNull(0) == Process.myUid()) return arrayOf(VClient.pkg!!)
                    "getComponentEnabledSetting" -> componentArg(args)?.let { if (isVirtual(it.packageName)) return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT }
                    "getApplicationEnabledSetting" -> if (isVirtual(args.getOrNull(0) as? String)) return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                    "setComponentEnabledSetting", "setApplicationEnabledSetting" -> {
                        val cn = componentArg(args)
                        if (cn != null && isVirtual(cn.packageName)) return null
                    }
                    "checkSignatures" -> {
                        val a = args.getOrNull(0) as? String; val b = args.getOrNull(1) as? String
                        if (isVirtual(a) && (isVirtual(b) || b == VirtualCore.hostPackage)) return PackageManager.SIGNATURE_MATCH
                    }
                    "resolveIntent" -> {
                        val intent = args.getOrNull(0) as? Intent
                        intent?.let { vpm.resolveActivity(it, slot) }?.let { return resolveInfo(it) }
                    }
                    "resolveService" -> {
                        val intent = args.getOrNull(0) as? Intent
                        intent?.let { vpm.resolveService(it, slot) }?.let { return resolveInfo(it) }
                    }
                    "queryIntentActivities" -> return merged(method, args) { vpm.queryActivities(it, slot).map(::resolveInfo) }
                    "queryIntentReceivers" -> return merged(method, args) { vpm.queryReceivers(it, slot).map { a -> resolveInfo(a) } }
                    "queryIntentServices" -> return merged(method, args) { vpm.queryServices(it, slot).map(::resolveInfo) }
                    "getInstalledPackages", "getInstalledApplications" -> return installed(method, args, n == "getInstalledPackages")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "yerel cevap uretilemedi: $n", t)
            }
            ArgFix.hostify(args)
            return forward(method, args)
        }

        private fun componentArg(args: Array<Any?>) = args.firstOrNull { it is ComponentName } as? ComponentName

        private fun resolveInfo(a: ActivityInfo) = ResolveInfo().also { it.activityInfo = a; it.priority = 0; it.isDefault = true; it.match = 0x100000 }
        private fun resolveInfo(s: ServiceInfo) = ResolveInfo().also { it.serviceInfo = s; it.priority = 0; it.isDefault = true; it.match = 0x100000 }

        /** Gercek sonuc (ParceledListSlice) + sanal sonuclar. */
        private fun merged(method: Method, args: Array<Any?>, virtual: (Intent) -> List<ResolveInfo>): Any? {
            val intent = args.firstOrNull { it is Intent } as? Intent
            val mine = if (intent != null) virtual(intent) else emptyList()
            ArgFix.hostify(args)
            var real = if (intent?.component != null && mine.isNotEmpty()) null else forward(method, args)
            // Ana uygulamanin (CloneX) bilesenleri klonun paylasim/cozumleme listelerinde gorunmesin.
            if (real != null) {
                val l = sliceToList(real)
                val host = VirtualCore.hostPackage
                val kept = l.filterNot { o -> (o as? ResolveInfo)?.let { r -> (r.activityInfo?.packageName ?: r.serviceInfo?.packageName ?: r.providerInfo?.packageName) == host } == true }
                if (kept.size != l.size) real = newSlice(ArrayList<Any?>(kept), method.returnType, real) ?: real
            }
            if (mine.isEmpty()) return real
            val list = ArrayList<Any?>(mine)
            if (real != null) list.addAll(sliceToList(real))
            return newSlice(list, method.returnType, real) ?: real
        }

        private fun installed(method: Method, args: Array<Any?>, packages: Boolean): Any? {
            ArgFix.hostify(args)
            val real = forward(method, args) ?: return null
            val host = VirtualCore.hostPackage
            val out = ArrayList<Any?>()
            val mine = vpm.packagesInSlot(slot)
            for (o in sliceToList(real)) {
                val name = if (packages) (o as? PackageInfo)?.packageName else (o as? ApplicationInfo)?.packageName
                if (name == host || name in mine) continue   // ana uygulamayi gizle, klon paketlerini sanal surumle degistir
                out.add(o)
            }
            val flags = flagsOf(args, 0)
            for (p in mine) {
                if (packages) vpm.packageInfo(p, slot, flags)?.let(out::add) else vpm.applicationInfo(p, slot)?.let(out::add)
            }
            return newSlice(out, method.returnType, real) ?: real
        }

        private fun sliceToList(slice: Any): List<Any?> = try {
            @Suppress("UNCHECKED_CAST") (Refl.call(slice, "getList") as List<Any?>)
        } catch (_: Throwable) {
            // Android 17: PackageInfoList / ApplicationInfoList gibi yeni sarmalayicilar.
            try {
                val m = slice.javaClass.methods.firstOrNull { it.parameterCount == 0 && List::class.java.isAssignableFrom(it.returnType) }
                @Suppress("UNCHECKED_CAST") ((m?.invoke(slice) as? List<Any?>) ?: emptyList())
            } catch (_: Throwable) { emptyList() }
        }

        /**
         * Yeni liste, yöntemin dönüş tipinde ([type]) bir sarmalayıcıda. Önce yapıcı/fabrika, olmazsa [like] (gerçek sonuç)
         * nesnesinin iç liste alanı yerinde değiştirilir. Tipe uymayan hiçbir şey döndürülmez; olmazsa null.
         */
        private fun newSlice(list: List<Any?>, type: Class<*>? = null, like: Any? = null): Any? {
            val t = type?.takeIf { it != Any::class.java && !List::class.java.isAssignableFrom(it) }
                ?: Class.forName("android.content.pm.ParceledListSlice")
            fun ok(o: Any?) = o != null && t.isInstance(o)
            try { Refl.newInstance(t, list).let { if (ok(it)) return it } } catch (_: Throwable) {}
            try {
                for (c in t.declaredConstructors) {
                    if (c.parameterCount == 1 && c.parameterTypes[0].isAssignableFrom(ArrayList::class.java)) {
                        c.isAccessible = true; val o = c.newInstance(ArrayList(list)); if (ok(o)) return o
                    }
                }
                for (m in t.declaredMethods) {
                    if (java.lang.reflect.Modifier.isStatic(m.modifiers) && m.parameterCount == 1 && t.isAssignableFrom(m.returnType) &&
                        m.parameterTypes[0].isAssignableFrom(ArrayList::class.java)) {
                        m.isAccessible = true; val o = m.invoke(null, ArrayList(list)); if (ok(o)) return o
                    }
                }
            } catch (_: Throwable) {}
            // Gerçek nesnenin iç List alanını değiştir (tip korunur).
            if (like != null && t.isInstance(like)) try {
                var c: Class<*>? = like.javaClass
                while (c != null && c != Any::class.java) {
                    for (f in c.declaredFields) {
                        if (!java.lang.reflect.Modifier.isStatic(f.modifiers) && List::class.java.isAssignableFrom(f.type)) {
                            f.isAccessible = true; f.set(like, ArrayList(list)); return like
                        }
                    }
                    c = c.superclass
                }
            } catch (_: Throwable) {}
            val diag = try {
                "ctor=" + t.declaredConstructors.joinToString { c -> c.parameterTypes.joinToString(",", "(", ")") { it.simpleName } } +
                    " alan=" + t.declaredFields.joinToString { it.type.simpleName + " " + it.name }
            } catch (_: Throwable) { "?" }
            com.clonex.engine.diag.CrashReports.warn("Liste sarmalayıcı oluşturulamadı: ${t.name} $diag")
            return null
        }
    }
}
