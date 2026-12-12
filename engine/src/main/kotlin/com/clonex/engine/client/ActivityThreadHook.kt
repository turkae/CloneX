package com.clonex.engine.client

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.Message
import android.util.Log
import com.clonex.engine.VirtualCore
import com.clonex.engine.intent.IntentRewriter
import com.clonex.engine.reflect.Refl

/**
 * ActivityThread.mH geri cagirimi: sistemden gelen stub etkinlik baslatma islemini (LaunchActivityItem /
 * LAUNCH_ACTIVITY) yakalayip Intent ve ActivityInfo'yu gercek klon bilesenine cevirir (stub -> gercek).
 */
object ActivityThreadHook {
    private const val TAG = "ATHook"
    private const val LAUNCH_ACTIVITY = 100        // SDK < 28
    private const val EXECUTE_TRANSACTION = 159    // SDK >= 28

    fun install() {
        val at = ActivityThreadRef.current()
        val h = Refl.get(at, ActivityThreadRef.clazz, "mH") as Handler
        val original = Refl.get(h, Handler::class.java, "mCallback") as Handler.Callback?
        Refl.set(h, Handler::class.java, "mCallback", Handler.Callback { msg ->
            try {
                when (msg.what) {
                    EXECUTE_TRANSACTION -> patchTransaction(msg)
                    LAUNCH_ACTIVITY -> patchRecord(msg.obj)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "mesaj yamasi", t)
            }
            original?.handleMessage(msg) ?: false
        })
    }

    private fun patchTransaction(msg: Message) {
        val tx = msg.obj ?: return
        @Suppress("UNCHECKED_CAST")
        val callbacks = (Refl.call(tx, "getCallbacks") as? List<Any>) ?: return
        for (item in callbacks) {
            if (item.javaClass.name.endsWith("LaunchActivityItem")) patchHolder(item)
        }
    }

    private fun patchRecord(record: Any?) { if (record != null) patchHolder(record) }

    /** `Intent` ve `ActivityInfo` tipli alanlari ada degil tipe gore bulur (surumler arasi alan adi farki). */
    private fun patchHolder(holder: Any) {
        val cls = holder.javaClass
        val intentField = Refl.fieldByType(cls, Intent::class.java) ?: return
        val infoField = Refl.fieldByType(cls, ActivityInfo::class.java) ?: return
        val stub = intentField.get(holder) as? Intent ?: return
        val shadow = IntentRewriter.unwrap(stub) ?: return
        if (!VClient.ensureBound(shadow.pkg, shadow.slot)) return  // baglanamadi: stub acilir ve kendini kapatir
        val real = shadow.target
        val comp = real.component ?: return
        val info = VirtualCore.vpm.activityInfo(comp, shadow.slot) ?: return
        real.setExtrasClassLoader(VClient.classLoader)
        intentField.set(holder, real)
        infoField.set(holder, info)
    }
}
