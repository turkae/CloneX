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
        hook("appops", "com.android.internal.app.IAppOpsService", ::DefaultHandler)
        hook("jobscheduler", "android.app.job.IJobScheduler", ::JobHandler)
    }

    private fun hook(name: String, iface: String, factory: (Any) -> HookHandler): Any? = try {
        BinderHook.install(name, iface, factory).also { if (it == null) Log.w(TAG, "$name kancalanamadi") }
    } catch (t: Throwable) { Log.e(TAG, "$name", t); null }

    private class DefaultHandler(target: Any) : HookHandler(target)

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
