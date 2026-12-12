package com.clonex.engine.stub

import android.app.Activity
import android.app.Service
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import com.clonex.engine.VirtualCore
import com.clonex.engine.client.VClient
import com.clonex.engine.client.VServiceRuntime
import com.clonex.engine.intent.IntentRewriter
import com.clonex.engine.reflect.Refl

/**
 * Stub bilesen tabanlari. AMS yalnizca bu siniflari gorur; klon bilesenleri ActivityThread kancasi
 * (activity) veya VServiceRuntime / VClient (service, receiver, provider, job) araciligiyla calistirilir.
 */
abstract class StubActivityBase : Activity() {
    /** Normalde hic orneklenmez (ActivityThreadHook gercek klon etkinligiyle degistirir). Baglama basarisizsa kapanir. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}

abstract class StubServiceBase : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        VServiceRuntime.onStartCommand(this, intent, flags, startId)
    override fun onBind(intent: Intent?): IBinder? = VServiceRuntime.onBind(this, intent)
    override fun onUnbind(intent: Intent?): Boolean = VServiceRuntime.onUnbind(this, intent)
    override fun onDestroy() { VServiceRuntime.onStubDestroyed(this); super.onDestroy() }
}

abstract class StubReceiverBase : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sh = IntentRewriter.unwrap(intent) ?: return
        if (!VClient.ensureBound(sh.pkg, sh.slot)) return
        val cn = sh.target.component ?: return
        VClient.dispatchReceiver(cn.className, sh.target, this)
    }
}

abstract class StubProviderBase : ContentProvider() {
    override fun onCreate(): Boolean = true
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "_vs_acquire" || arg == null) return null
        if (!VClient.ensureBoundFromTable()) return null
        val binder = VClient.providerBinder(arg) ?: return null
        return Bundle().apply { putBinder("binder", binder) }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}

abstract class StubJobServiceBase : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val ex = params.extras
        val cls = ex.getString("_vs_service") ?: return false
        val pkg = ex.getString("_vs_pkg") ?: return false
        val slot = ex.getInt("_vs_slot", 1)
        if (!VClient.ensureBound(pkg, slot)) return false   // surec baska bir klona ayrilmis
        val info = VirtualCore.vpm.serviceInfo(android.content.ComponentName(pkg, cls), slot) ?: return false
        val svc = VServiceRuntime.obtain(info) as? JobService ?: return false
        Refl.set(params, params.javaClass, "jobId", ex.getInt("_vs_jobid", params.jobId))
        svc.onBind(null)   // JobServiceEngine'i olusturur (jobFinished icin gerekli)
        return svc.onStartJob(params)
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val cls = params.extras.getString("_vs_service") ?: return false
        return (VServiceRuntime.peek(cls) as? JobService)?.onStopJob(params) ?: false
    }
}
