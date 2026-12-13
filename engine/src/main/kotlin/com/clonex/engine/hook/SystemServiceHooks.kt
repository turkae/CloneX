package com.clonex.engine.hook

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log
import com.clonex.engine.VirtualCore
import com.clonex.engine.client.VClient
import com.clonex.engine.core.CloneSettings
import com.clonex.engine.diag.CrashReports
import com.clonex.engine.reflect.Refl
import com.clonex.engine.stub.StubNames
import java.lang.reflect.Method

/** INotificationManager, IClipboard, IAlarmManager, IJobScheduler, IAccountManager kancalari (ServiceManager.sCache). */
object SystemServiceHooks {
    private const val TAG = "SvcHooks"
    const val SILENT_CHANNEL = "clonex_silent"

    fun installAll() {
        hook("notification", "android.app.INotificationManager", ::NotificationHandler)?.let { hooked ->
            // NotificationManager.sService statik onbellegi
            Refl.clazz("android.app.NotificationManager")?.let { Refl.set(null, it, "sService", hooked) }
        }
        hook("clipboard", "android.content.IClipboard", ::DefaultHandler)
        hook("alarm", "android.app.IAlarmManager", ::DefaultHandler)
        hook("account", "android.accounts.IAccountManager", ::DefaultHandler)
        hook("shortcut", "android.content.pm.IShortcutService", ::ShortcutHandler)
        // Context.getPackageName() ile paket adi gonderen diger yoneticiler: ana paketle iletilir (merkezi hostify).
        hook("launcherapps", "android.content.pm.ILauncherApps", ::DefaultHandler)
        hook("backup", "android.app.backup.IBackupManager", ::DefaultHandler)
        hook("role", "android.app.role.IRoleManager", ::DefaultHandler)
        hook("credential", "android.credentials.ICredentialManager", ::CredentialHandler)
        hook("appops", "com.android.internal.app.IAppOpsService", ::DefaultHandler)
        hook("appwidget", "com.android.internal.appwidget.IAppWidgetService", ::AppWidgetHandler)
        hook("locale", "android.app.ILocaleManager", ::LocaleHandler)
        hook("jobscheduler", "android.app.job.IJobScheduler", ::JobHandler)
    }

    /** Uygulama bağlamının AppWidgetManager'i servis kancasından önce oluşmuş olabilir: paket adı ve servis alanını yerinde düzelt. */
    fun patchAppWidget(ctx: android.content.Context) {
        try {
            val mgr = ctx.getSystemService("appwidget") ?: return
            Refl.set(mgr, "mPackageName", com.clonex.engine.VirtualCore.hostPackage)
            val svc = Refl.get(mgr, "mService") ?: return
            if (!java.lang.reflect.Proxy.isProxyClass(svc.javaClass)) {
                val iface = Refl.clazz("com.android.internal.appwidget.IAppWidgetService") ?: return
                Refl.set(mgr, "mService", ProxyFactory.create(iface, AppWidgetHandler(svc)))
            }
        } catch (t: Throwable) { CrashReports.warn("AppWidgetManager yamalanamadı: ${t.message}") }
    }

    private fun hook(name: String, iface: String, factory: (Any) -> HookHandler): Any? = try {
        BinderHook.install(name, iface, factory).also { if (it == null) { Log.w(TAG, "$name kancalanamadi"); CrashReports.warn("Sistem servisi kancalanamadı: $name") } }
    } catch (t: Throwable) { Log.e(TAG, "$name", t); null }

    private class DefaultHandler(target: Any) : HookHandler(target)

    /** Widget servisi: klon paketi ana UID'ye ait degil; sorgular guvenli bos sonucla biter (klonun yakalanmayan hatasi olmasin). */
    private class AppWidgetHandler(target: Any) : HookHandler(target) {
        private fun safeDefault(r: Class<*>): Any? = when {
            r == IntArray::class.java -> IntArray(0)
            r == java.lang.Boolean.TYPE -> false
            r == Integer.TYPE -> 0
            r == java.lang.Long.TYPE -> 0L
            List::class.java.isAssignableFrom(r) -> ArrayList<Any?>()
            else -> null
        }

        override fun intercept(method: Method, args: Array<Any?>): Any? {
            if (!VClient.isActive) return forward(method, args)
            // Klon paketine ait ComponentName (ana UID'ye ait degil): servis reddeder; widget yok = bos sonuc.
            val guest = VClient.pkg
            if (args.any { it is ComponentName && it.packageName == guest }) return safeDefault(method.returnType)
            return try { forward(method, args) } catch (e: SecurityException) {
                if (warned.add(method.name)) CrashReports.warn("AppWidget ${method.name}: ${e.message}")
                safeDefault(method.returnType)
            }
        }

        private companion object { val warned = java.util.Collections.synchronizedSet(HashSet<String>()) }
    }

    /** Uygulama dili: klon icin yerel saklanir (ana uygulamanin dilini degistirmez). */
    private class LocaleHandler(target: Any) : HookHandler(target) {
        override fun intercept(method: Method, args: Array<Any?>): Any? {
            if (!VClient.isActive) return forward(method, args)
            when (method.name) {
                "setApplicationLocales" -> {
                    val list = args.firstOrNull { it is android.os.LocaleList } as? android.os.LocaleList
                    GuestLocale.save(list)
                    GuestLocale.apply(list ?: android.os.LocaleList.getEmptyLocaleList())
                    return null
                }
                "getApplicationLocales" -> return GuestLocale.load() ?: android.os.LocaleList.getEmptyLocaleList()
            }
            return forward(method, args)
        }
    }

    // ---------------------------------------------------------------- Shortcut servisi
    /**
     * ShortcutManager paket adini Context.getPackageName() (klon) ile gonderir; sistem cagri UID'sinin paketiyle
     * karsilastirip "Calling package name mismatch" firlatir. Okuma cagrilari ana paket adiyla iletilir.
     * Dinamik kisayol YAZMA cagrilari ise ana uygulamanin kisayollarini bozmamak icin klonda etkisiz (basarili) doner;
     * klonun ana ekran kisayollari uygulama paneli uzerinden (Shortcuts) yonetilir.
     */
    private class ShortcutHandler(target: Any) : HookHandler(target) {
        private val noop = setOf(
            "setDynamicShortcuts", "addDynamicShortcuts", "updateShortcuts", "removeDynamicShortcuts", "removeAllDynamicShortcuts",
            "removeLongLivedShortcuts", "disableShortcuts", "enableShortcuts", "reportShortcutUsed", "pushDynamicShortcut",
            "setShortcutsVisibility", "updateShortcutVisibilityCallbacks",
        )
        override fun intercept(method: Method, args: Array<Any?>): Any? {
            if (VClient.isActive && method.name in noop) {
                return when (method.returnType) {
                    java.lang.Boolean.TYPE -> true
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    else -> null
                }
            }
            return super.intercept(method, args)
        }
    }

    // ---------------------------------------------------------------- Credential Manager
    /**
     * Android 14+ CredentialManager: istekte izinli saglayici listesi (allowedProviders) veya origin varsa sistem
     * CREDENTIAL_MANAGER_SET_ALLOWED_PROVIDERS / SET_ORIGIN (imza izni) ister; sıradan uygulamalarda bu alanlar bos olmali.
     * Klonda bu alanlari temizler; yine de yetki hatasi gelirse uygulamaya cokme yerine "kimlik bilgisi yok" hatasi doner.
     */
    private class CredentialHandler(target: Any) : HookHandler(target) {
        override fun intercept(method: Method, args: Array<Any?>): Any? {
            if (!VClient.isActive || !method.name.startsWith("execute")) return super.intercept(method, args)
            args.forEach { a -> if (a != null) sanitize(a) }
            return try {
                super.intercept(method, args)
            } catch (t: Throwable) {
                if (!isPermissionFailure(t)) throw t
                com.clonex.engine.diag.CrashReports.warn("CredentialManager ${method.name}: yetki hatası, uygulamaya 'kimlik bilgisi yok' döndürüldü (${t.message?.take(120)})")
                deliverError(method, args, t.message ?: "yetki yok")
                null
            }
        }

        private fun isPermissionFailure(t: Throwable): Boolean {
            var c: Throwable? = t; var n = 0
            while (c != null && n++ < 8) {
                if (c is SecurityException || (c.message?.contains("does not have android.permission") == true)) return true
                c = c.cause
            }
            return false
        }

        private fun sanitize(req: Any) {
            val n = req.javaClass.name
            if (n != "android.credentials.GetCredentialRequest" && n != "android.credentials.CreateCredentialRequest") return
            try {
                com.clonex.engine.reflect.Refl.set(req, req.javaClass, "mOrigin", null)
                val opts = com.clonex.engine.reflect.Refl.get(req, req.javaClass, "mCredentialOptions") as? List<*>
                opts?.forEach { o ->
                    if (o != null) com.clonex.engine.reflect.Refl.set(o, o.javaClass, "mAllowedProviders", android.util.ArraySet<android.content.ComponentName>())
                }
            } catch (_: Throwable) {}
        }

        private fun deliverError(method: Method, args: Array<Any?>, msg: String) {
            val cb = args.firstOrNull { it != null && it.javaClass.name.let { n -> n.contains("Callback") || it.javaClass.interfaces.any { i -> i.name.contains("Callback") } } } ?: return
            val type = when {
                method.name.contains("Create") -> "android.credentials.CreateCredentialException.TYPE_NO_CREATE_OPTIONS"
                method.name.contains("Clear") -> "android.credentials.ClearCredentialStateException.TYPE_UNKNOWN"
                else -> "android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL"
            }
            try { cb.javaClass.getMethod("onError", String::class.java, String::class.java).invoke(cb, type, msg) } catch (_: Throwable) {}
        }
    }

    // ---------------------------------------------------------------- Bildirimler
    private class NotificationHandler(target: Any) : HookHandler(target) {
        override fun intercept(method: Method, args: Array<Any?>): Any? {
            val guest = VClient.pkg
            if (guest != null) {
                val prefix = "vs:${VClient.slot}:$guest:"
                when (method.name) {
                    "enqueueNotificationWithTag" -> {
                        val s = VClient.settings
                        if (s.notificationMode == CloneSettings.NotificationMode.HIDE) return null
                        val tagIdx = firstTagIndex(args)
                        if (tagIdx >= 0) args[tagIdx] = prefix + ((args[tagIdx] as String?) ?: "")
                        val n = args.firstOrNull { it is Notification } as? Notification
                        if (n != null) decorate(n, s)
                    }
                    "cancelNotificationWithTag" -> {
                        val tagIdx = firstTagIndex(args)
                        if (tagIdx >= 0) args[tagIdx] = prefix + ((args[tagIdx] as String?) ?: "")
                    }
                    "cancelAllNotifications" -> {
                        cancelAllOfClone(prefix)
                        return null
                    }
                }
            }
            ArgFix.hostify(args)
            return forward(method, args)
        }

        /** enqueueNotificationWithTag(pkg, opPkg, tag, id, notification, userId): tag, ikinci String'den sonraki arguman. */
        private fun firstTagIndex(args: Array<Any?>): Int {
            val strs = args.indices.filter { args[it] is String }
            // (pkg, [opPkg], tag): tag = id'den (ilk Int) hemen onceki arguman
            val intIdx = args.indexOfFirst { it is Int }
            return if (intIdx > 0) intIdx - 1 else strs.lastOrNull() ?: -1
        }

        private fun decorate(n: Notification, s: CloneSettings) {
            if (s.notificationMode == CloneSettings.NotificationMode.SILENT) {
                n.sound = null; n.vibrate = null; n.defaults = 0
                n.flags = n.flags or Notification.FLAG_ONLY_ALERT_ONCE
                ensureSilentChannel()
                Refl.set(n, Notification::class.java, "mChannelId", SILENT_CHANNEL)
            }
            if (s.label.isNotBlank() && n.extras != null && !n.extras.containsKey(Notification.EXTRA_SUB_TEXT)) {
                n.extras.putCharSequence(Notification.EXTRA_SUB_TEXT, s.label)
            }
        }

        private fun cancelAllOfClone(prefix: String) {
            try {
                val nm = VirtualCore.context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                for (sbn in nm.activeNotifications) if (sbn.tag?.startsWith(prefix) == true) nm.cancel(sbn.tag, sbn.id)
            } catch (t: Throwable) { Log.w(TAG, "cancelAll", t) }
        }

        private fun ensureSilentChannel() {
            try {
                val nm = VirtualCore.context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (nm.getNotificationChannel(SILENT_CHANNEL) == null) {
                    nm.createNotificationChannel(NotificationChannel(SILENT_CHANNEL, "Sessiz klon bildirimleri", NotificationManager.IMPORTANCE_LOW).apply {
                        setSound(null, null); enableVibration(false)
                    })
                }
            } catch (t: Throwable) { Log.w(TAG, "silent channel", t) }
        }
    }

    // ---------------------------------------------------------------- JobScheduler
    /**
     * JobInfo.service klonun JobService'inden StubJobService'e cevrilir; orijinal bilesen ve is kimligi extras'a yazilir.
     * Is kimligi, ayni UID'yi paylasan klonlar arasi cakismayi onlemek icin surec dizinine gore kodlanir.
     */
    private class JobHandler(target: Any) : HookHandler(target) {
        override fun intercept(method: Method, args: Array<Any?>): Any? {
            if (VClient.isActive) {
                val job = args.firstOrNull { it != null && it.javaClass.name == "android.app.job.JobInfo" }
                if (job != null && (method.name == "schedule" || method.name == "enqueue" || method.name == "scheduleAsPackage")) rewriteJob(job)
                if (method.name == "cancel") {
                    val i = args.indexOfFirst { it is Int }
                    if (i >= 0) args[i] = encodeId(args[i] as Int)
                }
            }
            ArgFix.hostify(args)
            return forward(method, args)
        }

        private fun encodeId(id: Int) = ((VirtualCore.stubIndex + 1) shl 24) or (id and 0xFFFFFF)

        private fun rewriteJob(job: Any) {
            val cls = job.javaClass
            val service = Refl.get(job, cls, "service") as? ComponentName ?: return
            val extras = Refl.call(job, cls, "getExtras") as? android.os.PersistableBundle ?: return
            val id = Refl.get(job, cls, "jobId") as? Int ?: return
            extras.putString("_vs_service", service.className)
            extras.putString("_vs_pkg", VClient.pkg)
            extras.putInt("_vs_slot", VClient.slot)
            extras.putInt("_vs_jobid", id)
            Refl.set(job, cls, "service", ComponentName(VirtualCore.hostPackage, StubNames.jobService(VirtualCore.stubIndex)))
            Refl.set(job, cls, "jobId", encodeId(id))
        }
    }
}
