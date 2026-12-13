package com.clonex.engine.hook

import android.app.Notification
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import com.clonex.engine.VirtualCore
import com.clonex.engine.client.VClient
import com.clonex.engine.client.VServiceRuntime
import com.clonex.engine.compat.ModernAndroid
import com.clonex.engine.intent.IntentRewriter
import com.clonex.engine.reflect.Refl
import com.clonex.engine.stub.StubNames
import java.lang.reflect.Method

/** IActivityManager (SDK < 29) ve IActivityTaskManager (SDK >= 29) icin dinamik proxy. */
object ActivityManagerHook {
    private const val TAG = "AmsHook"

    fun install() {
        installSingleton("android.app.ActivityManager", "IActivityManagerSingleton", "android.app.IActivityManager")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            installSingleton("android.app.ActivityTaskManager", "IActivityTaskManagerSingleton", "android.app.IActivityTaskManager")
    }

    private fun installSingleton(holder: String, field: String, ifaceName: String) {
        val hc = Refl.clazz(holder) ?: throw IllegalStateException("$holder sınıfı yok")
        val iface = Refl.clazz(ifaceName) ?: throw IllegalStateException("$ifaceName arayüzü yok")
        // Alan adı sürümler arasında değişebilir (SDK 36–37): önce ad, sonra android.util.Singleton tipine göre ara.
        val singleton = Refl.getStatic(hc, field)
            ?: hc.declaredFields.firstOrNull { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type.name == "android.util.Singleton" }
                ?.let { f -> try { f.isAccessible = true; f.get(null) } catch (_: Throwable) { null } }
            ?: throw IllegalStateException("$holder içinde Singleton alanı bulunamadı")
        try { Refl.call(singleton, "get") } catch (_: Throwable) {}   // tembel olusturmayi tetikle
        val current = Refl.get(singleton, "mInstance")
            ?: Refl.fieldByType(singleton.javaClass, Any::class.java)?.let { null }
            ?: throw IllegalStateException("$holder Singleton.mInstance boş")
        if (java.lang.reflect.Proxy.isProxyClass(current.javaClass)) return
        Refl.set(singleton, "mInstance", ProxyFactory.create(iface, AmsHandler(current)))
        Log.i(TAG, "$ifaceName kancasi kuruldu")
    }

    private val ACTIVITY_METHODS = setOf(
        "startActivity", "startActivityAsUser", "startActivityAndWait", "startActivityWithConfig", "startActivityAsCaller",
    )

    private class AmsHandler(target: Any) : HookHandler(target) {
        override fun intercept(method: Method, args: Array<Any?>): Any? {
            val name = method.name
            if (VClient.isActive) {
                when {
                    name in ACTIVITY_METHODS -> {
                        rewriteFirstIntent(args) { Rewrites.activity(it) }
                        val bi = method.parameterTypes.indexOfLast { it == android.os.Bundle::class.java }
                        if (bi >= 0 && args[bi] == null) args[bi] = ModernAndroid.balOptions()
                    }
                    name == "startActivities" -> rewriteIntentArray(args) { Rewrites.activity(it) }
                    name == "startService" -> rewriteFirstIntent(args) { Rewrites.service(it, IntentRewriter.CMD_START) }
                    name == "stopService" -> {
                        val i = args.firstOrNull { it is Intent } as? Intent
                        val stub = i?.let { Rewrites.service(it, IntentRewriter.CMD_STOP) }
                        if (stub != null) {
                            try { VirtualCore.context.startService(stub) } catch (t: Throwable) { Log.w(TAG, "stopService", t) }
                            return 1
                        }
                    }
                    name.startsWith("bindService") || name == "bindIsolatedService" ->
                        rewriteFirstIntent(args) { Rewrites.service(it, IntentRewriter.CMD_BIND) }
                    name == "stopServiceToken" -> {
                        val token = args.firstOrNull { it is IBinder } as? IBinder
                        if (token != null && VServiceRuntime.isLocalToken(token)) return VServiceRuntime.stopByToken(token)
                    }
                    name == "setServiceForeground" -> {
                        val token = args.firstOrNull { it is IBinder } as? IBinder
                        if (token != null && VServiceRuntime.isLocalToken(token)) {
                            val ints = args.filterIsInstance<Int>()
                            val notif = args.firstOrNull { it is Notification } as? Notification
                            VServiceRuntime.foreground(token, ints.getOrElse(0) { 0 }, notif, ints.getOrElse(1) { 0 }, ints.getOrElse(2) { 0 })
                            return null
                        }
                    }
                    name == "serviceDoneExecuting" -> {
                        val token = args.firstOrNull { it is IBinder } as? IBinder
                        if (token != null && VServiceRuntime.isLocalToken(token)) return null
                    }
                    name == "publishContentProviders" -> return null  // klon provider'lari sistemde kayitli degil
                    name.startsWith("broadcastIntent") -> return handleBroadcast(method, args)
                    name.startsWith("getIntentSender") -> rewriteIntentSender(args)
                    name == "getContentProvider" -> return handleGetContentProvider(method, args)
                }
            }
            if (name.startsWith("registerReceiver") && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val last = args.lastIndex
                if (last >= 0 && args[last] is Int && args.any { it is IntentFilter })
                    args[last] = ModernAndroid.fixReceiverFlags(args[last] as Int, exported = true)
            }
            if (name == "getMyMemoryState" && VClient.isActive) {
                val r = forward(method, args)
                try {
                    val guest = VClient.pkg
                    (args.firstOrNull { it is android.app.ActivityManager.RunningAppProcessInfo } as? android.app.ActivityManager.RunningAppProcessInfo)
                        ?.let { if (guest != null) { it.processName = VClient.appInfo?.processName ?: guest; it.pkgList = arrayOf(guest) } }
                } catch (_: Throwable) {}
                return r
            }
            if (name == "getRunningAppProcesses" && VClient.isActive) {
                val r = forward(method, args)
                try {
                    val me = android.os.Process.myPid()
                    val guest = VClient.pkg
                    (r as? List<*>)?.forEach { p ->
                        if (p is android.app.ActivityManager.RunningAppProcessInfo && p.pid == me && guest != null) {
                            p.processName = VClient.appInfo?.processName ?: guest
                            p.pkgList = arrayOf(guest)
                        }
                    }
                } catch (_: Throwable) {}
                return r
            }
            ArgFix.hostify(args)
            return forward(method, args)
        }

        private inline fun rewriteFirstIntent(args: Array<Any?>, f: (Intent) -> Intent?) {
            val i = args.indexOfFirst { it is Intent }
            if (i < 0) return
            val stub = f(args[i] as Intent)
            if (stub != null) args[i] = stub
        }

        private inline fun rewriteIntentArray(args: Array<Any?>, f: (Intent) -> Intent?) {
            val i = args.indexOfFirst { it is Array<*> && it.isArrayOf<Intent>() }
            if (i < 0) return
            @Suppress("UNCHECKED_CAST")
            val arr = (args[i] as Array<Intent>).copyOf()
            for (k in arr.indices) f(arr[k])?.let { arr[k] = it }
            args[i] = arr
        }

        private fun handleBroadcast(method: Method, args: Array<Any?>): Any? {
            val idx = args.indexOfFirst { it is Intent }
            var extra: List<Intent> = emptyList()
            if (idx >= 0) {
                val orig = args[idx] as Intent
                val explicit = Rewrites.receiver(orig)
                if (explicit != null) args[idx] = explicit
                else {
                    extra = Rewrites.implicitBroadcastExtras(orig)
                    args[idx] = Rewrites.fixPackage(orig)
                }
            }
            ArgFix.hostify(args)
            val r = forward(method, args)
            for (e in extra) try { VirtualCore.context.sendBroadcast(e) } catch (t: Throwable) { Log.w(TAG, "ek yayin", t) }
            return r
        }

        /** PendingIntent: hedef intent'leri stub'a cevir, FLAG_IMMUTABLE/MUTABLE belirtilmemisse FLAG_MUTABLE ekle (SDK >= 31). */
        private fun rewriteIntentSender(args: Array<Any?>) {
            val type = args.firstOrNull() as? Int ?: return
            val ii = args.indexOfFirst { it is Array<*> && it.isArrayOf<Intent>() }
            if (ii < 0) return
            @Suppress("UNCHECKED_CAST")
            val arr = (args[ii] as Array<Intent>).copyOf()
            for (k in arr.indices) {
                val stub = when (type) {
                    1 -> Rewrites.receiver(arr[k])
                    2 -> Rewrites.activity(arr[k])
                    4, 5 -> Rewrites.service(arr[k], IntentRewriter.CMD_START)
                    else -> null
                }
                if (stub != null) arr[k] = stub
            }
            args[ii] = arr
            // flags: resolvedTypes (String[]) alanindan sonraki ilk Int
            val ti = args.indexOfFirst { it is Array<*> && it.isArrayOf<String>() }
            val fi = (maxOf(ti, ii) + 1 until args.size).firstOrNull { args[it] is Int }
            if (fi != null) args[fi] = ModernAndroid.fixPendingIntentFlags(args[fi] as Int)
        }

        /**
         * Baska bir klona ait ContentProvider otoritesi istenirse: o klonun surecindeki StubProvider'a yonlen,
         * `_vs_acquire` cagrisiyla gercek IContentProvider baglayicisini al ve holder.provider'a yaz.
         */
        private fun handleGetContentProvider(method: Method, args: Array<Any?>): Any? {
            val strIdx = args.indices.filter { args[it] is String }
            val nameIdx = strIdx.getOrNull(1)
            val authority = nameIdx?.let { args[it] as String }
            val vpm = VirtualCore.vpm
            val owner = if (authority != null) vpm.resolveProvider(authority, VClient.slot) else null
            if (nameIdx != null && owner != null && owner.packageName != VClient.pkg) {
                // Başka bir klonun sağlayıcısı: o klon çalışmıyorsa SESSİZCE başlatma (klonlar yalnızca kullanıcı açınca çalışır).
                if (!VirtualCore.isRunning(owner.packageName, VClient.slot)) return null
                val idx = VirtualCore.ensureProcess(owner.packageName, VClient.slot)
                val stubAuthority = StubNames.providerAuthority(VirtualCore.hostPackage, idx)
                args[nameIdx] = stubAuthority
                ArgFix.hostify(args)
                val holder = forward(method, args)
                try {
                    val b: Bundle? = VirtualCore.context.contentResolver.call(
                        android.net.Uri.parse("content://$stubAuthority"), "_vs_acquire", authority, null)
                    val binder = b?.getBinder("binder")
                    if (holder != null && binder != null) {
                        val stub = Refl.clazz("android.content.IContentProvider\$Stub")
                        val provider = Refl.call(null, stub!!, "asInterface", binder)
                        Refl.set(holder, holder.javaClass, "provider", provider)
                    }
                } catch (t: Throwable) { Log.e(TAG, "provider koprusu", t) }
                return holder
            }
            ArgFix.hostify(args)
            val holder = forward(method, args)
            if (holder != null) ContentProviderHook.wrapHolder(holder)
            return holder
        }
    }
}
