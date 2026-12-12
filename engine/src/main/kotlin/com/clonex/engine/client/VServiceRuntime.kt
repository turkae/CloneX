package com.clonex.engine.client

import android.app.Notification
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.clonex.engine.VirtualCore
import com.clonex.engine.intent.IntentRewriter
import com.clonex.engine.reflect.Refl

/**
 * Klon Service yasam dongusu yoneticisi (VServiceManager). AMS'e yalnizca StubService gorunur;
 * klon servisleri ActivityThread.handleCreateService yerine burada elle olusturulur ve baglanir.
 */
object VServiceRuntime {
    private const val TAG = "VService"

    private class Running(val info: ServiceInfo, val service: Service, val token: Binder) {
        var started = false
        var binds = 0
        var startId = 0
    }

    private val running = LinkedHashMap<String, Running>()
    private val byToken = HashMap<IBinder, Running>()
    @Volatile private var stubService: Service? = null

    /** JobService gibi dis giris noktalari icin: klon servisini (gerekirse olusturup) dondurur. */
    @Synchronized
    fun obtain(info: ServiceInfo): Service? = create(info)?.service

    @Synchronized
    fun peek(className: String): Service? = running[className]?.service

    fun isLocalToken(t: IBinder) = synchronized(this) { byToken.containsKey(t) }

    private fun create(info: ServiceInfo): Running? {
        running[info.name]?.let { return it }
        val app = VClient.application ?: return null
        val apk = VClient.loadedApk ?: return null
        try {
            val cl = VClient.classLoader ?: return null
            val service = cl.loadClass(info.name).getDeclaredConstructor().newInstance() as Service
            val at = ActivityThreadRef.current()
            val implCls = Class.forName("android.app.ContextImpl")
            val ctx = Refl.call(null, implCls, "createAppContext", at, apk) as Context
            ContextFixer.fix(ctx)
            Refl.call(ctx, implCls, "setOuterContext", service)
            val token = Binder()
            val am = Refl.call(null, Class.forName("android.app.ActivityManager"), "getService")
            service.javaClass.let { Refl.call(service, android.app.Service::class.java, "attach", ctx, at, info.name, token, app, am) }
            val r = Running(info, service, token)
            running[info.name] = r
            byToken[token] = r
            service.onCreate()
            return r
        } catch (t: Throwable) {
            Log.e(TAG, "servis olusturulamadi ${info.name}", t)
            return null
        }
    }

    private fun destroy(r: Running) {
        running.remove(r.info.name); byToken.remove(r.token)
        try { r.service.onDestroy() } catch (t: Throwable) { Log.w(TAG, "onDestroy", t) }
        if (running.isEmpty()) stubService?.let { try { it.stopSelf() } catch (_: Throwable) {} }
    }

    private fun resolve(stubIntent: Intent): Triple<IntentRewriter.Shadow, ServiceInfo, Intent>? {
        val sh = IntentRewriter.unwrap(stubIntent) ?: return null
        if (!VClient.ensureBound(sh.pkg, sh.slot)) return null
        val comp = sh.target.component ?: return null
        val info = VirtualCore.vpm.serviceInfo(comp, sh.slot) ?: return null
        sh.target.setExtrasClassLoader(VClient.classLoader)
        return Triple(sh, info, sh.target)
    }

    // ---- StubService geri cagirimlari ----
    @Synchronized
    fun onStartCommand(stub: Service, intent: Intent?, flags: Int, startId: Int): Int {
        stubService = stub
        val (sh, info, real) = intent?.let(::resolve) ?: run { maybeStop(stub); return Service.START_NOT_STICKY }
        if (sh.cmd == IntentRewriter.CMD_STOP) {
            running[info.name]?.let { r -> r.started = false; if (r.binds <= 0) destroy(r) }
            maybeStop(stub)
            return Service.START_NOT_STICKY
        }
        val r = create(info) ?: run { maybeStop(stub); return Service.START_NOT_STICKY }
        r.started = true
        r.startId++
        try { r.service.onStartCommand(real, flags, r.startId) } catch (t: Throwable) { Log.e(TAG, "onStartCommand", t) }
        return Service.START_NOT_STICKY
    }

    @Synchronized
    fun onBind(stub: Service, intent: Intent?): IBinder? {
        stubService = stub
        val (_, info, real) = intent?.let(::resolve) ?: return null
        val r = create(info) ?: return null
        r.binds++
        return try { r.service.onBind(real) } catch (t: Throwable) { Log.e(TAG, "onBind", t); null }
    }

    @Synchronized
    fun onUnbind(stub: Service, intent: Intent?): Boolean {
        val (_, info, real) = intent?.let(::resolve) ?: return false
        val r = running[info.name] ?: return false
        r.binds = maxOf(0, r.binds - 1)
        val again = try { r.service.onUnbind(real) } catch (t: Throwable) { false }
        if (!r.started && r.binds == 0) destroy(r)
        maybeStop(stub)
        return again
    }

    @Synchronized
    fun onStubDestroyed(stub: Service) {
        if (stubService === stub) stubService = null
        // Stub servis sistem tarafindan oldurulduyse, calisan klon servisleri de sonlandirilir.
        running.values.toList().forEach { destroy(it) }
    }

    private fun maybeStop(stub: Service) { if (running.isEmpty()) try { stub.stopSelf() } catch (_: Throwable) {} }

    // ---- Klon servisinin AMS cagrilari (VClient AMS proxy'sinden) ----
    @Synchronized
    fun stopByToken(token: IBinder): Boolean {
        val r = byToken[token] ?: return false
        r.started = false
        if (r.binds <= 0) destroy(r)
        return true
    }

    @Synchronized
    fun foreground(token: IBinder, id: Int, n: Notification?, flags: Int, type: Int) {
        val stub = stubService ?: return
        try {
            if (n == null) { stub.stopForeground(Service.STOP_FOREGROUND_REMOVE); return }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) stub.startForeground(id, n, type) else stub.startForeground(id, n)
        } catch (t: Throwable) { Log.w(TAG, "startForeground", t) }
    }
}
