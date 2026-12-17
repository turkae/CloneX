package com.clonex.engine.client

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.Message
import android.util.Log
import com.clonex.engine.VirtualCore
import com.clonex.engine.diag.CrashReports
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
                CrashReports.record("ActivityThread mesaj yaması", t)
            }
            original?.handleMessage(msg) ?: false
        })
    }

    /** SDK <= 34: getCallbacks(); SDK 35+: getTransactionItems(); olmazsa List tipli alanlar taranir. */
    private fun transactionItems(tx: Any): List<Any> {
        val out = ArrayList<Any>()
        for (m in listOf("getCallbacks", "getTransactionItems")) {
            try { (Refl.call(tx, m) as? List<*>)?.filterNotNull()?.let(out::addAll) } catch (_: Throwable) {}
        }
        if (out.isEmpty()) {
            var k: Class<*>? = tx.javaClass
            while (k != null && k != Any::class.java) {
                for (f in k.declaredFields) {
                    if (java.lang.reflect.Modifier.isStatic(f.modifiers) || !List::class.java.isAssignableFrom(f.type)) continue
                    try { f.isAccessible = true; (f.get(tx) as? List<*>)?.filterNotNull()?.let(out::addAll) } catch (_: Throwable) {}
                }
                k = k.superclass
            }
        }
        return out
    }

    /**
     * handleStartActivity ilk satirda `if (!r.stopped) throw ISE("Can't start activity that is not stopped.")` der.
     * Kayit ON_CREATE/ON_STOP durumundayken stopped=false kalmissa (ornegin sahte stub gecisi sonrasi) AOSP bu
     * hatayi atar; baslatma oncesi bayragi yasam dongusu durumuyla tutarli hale getir. Yalniz etkinlik nesnesi varsa.
     */
    private fun syncStopped(tx: Any, items: List<Any>) {
        try {
            val needs = items.any { it.javaClass.name.contains("StartActivityItem") || it.javaClass.name.contains("ResumeActivityItem") } ||
                (try { Refl.call(tx, "getLifecycleStateRequest")?.javaClass?.name?.let { it.contains("Start") || it.contains("Resume") } } catch (_: Throwable) { null } == true)
            if (!needs) return
            val token = try { Refl.call(tx, "getActivityToken") } catch (_: Throwable) { null } ?: return
            val at = ActivityThreadRef.current()
            val map = Refl.get(at, ActivityThreadRef.clazz, "mActivities") as? Map<*, *> ?: return
            val r = map[token] ?: return
            if (Refl.get(r, "activity") == null) return
            val stopped = Refl.get(r, "stopped") as? Boolean ?: return
            val state = try { Refl.call(r, "getLifecycleState") as? Int } catch (_: Throwable) { null } ?: return
            if (!stopped && (state == 1 || state == 5)) {
                if (Refl.set(r, "stopped", true)) CrashReports.warn("ActivityClientRecord.stopped yaşam döngüsü durumuna ($state) göre düzeltildi")
            }
        } catch (_: Throwable) {}
    }

    private fun patchTransaction(msg: Message) {
        val tx = msg.obj ?: return
        val items = transactionItems(tx)
        syncStopped(tx, items)
        for (item in items) {
            if (item.javaClass.name.contains("LaunchActivityItem")) {
                if (!patchHolder(item, 0) && !reportedLayout) {
                    reportedLayout = true
                    CrashReports.record("LaunchActivityItem yamalanamadı (SDK ${android.os.Build.VERSION.SDK_INT})", null,
                        "Sınıf: ${item.javaClass.name}\nAlanlar:\n" + describe(item))
                }
            }
        }
    }

    @Volatile private var reportedLayout = false

    private fun describe(o: Any): String {
        val sb = StringBuilder()
        var k: Class<*>? = o.javaClass
        while (k != null && k != Any::class.java) {
            k.declaredFields.forEach { sb.appendLine("  ${k!!.simpleName}.${it.name}: ${it.type.name}") }
            k = k.superclass
        }
        return sb.toString()
    }

    private fun patchRecord(record: Any?) { if (record != null) patchHolder(record, 0) }

    /**
     * `Intent` ve `ActivityInfo` tipli alanlari ada degil TIPE gore bulur; SDK 36-37'de bu alanlar ic ice bir
     * nesneye tasinmissa bir seviye icerideki nesnelerde de arar. Yamalandiysa true.
     */
    private fun patchHolder(holder: Any, depth: Int): Boolean {
        val cls = holder.javaClass
        val intentField = Refl.fieldByType(cls, Intent::class.java)
        val infoField = Refl.fieldByType(cls, ActivityInfo::class.java)
        if (intentField == null || infoField == null) {
            if (depth >= 2) return false
            var k: Class<*>? = cls
            while (k != null && k != Any::class.java) {
                for (f in k.declaredFields) {
                    if (java.lang.reflect.Modifier.isStatic(f.modifiers) || f.type.isPrimitive) continue
                    if (!f.type.name.startsWith("android.") && !f.type.name.startsWith("com.android.")) continue
                    val inner = try { f.isAccessible = true; f.get(holder) } catch (_: Throwable) { null } ?: continue
                    if (patchHolder(inner, depth + 1)) return true
                }
                k = k.superclass
            }
            return false
        }
        val stub = intentField.get(holder) as? Intent ?: return true
        val shadow = IntentRewriter.unwrap(stub) ?: return true      // stub degil: dokunma
        if (!VClient.ensureBound(shadow.pkg, shadow.slot, byUser = true)) return true  // hata VClient tarafindan raporlandi
        val real = shadow.target
        val comp = real.component ?: return true
        val info = VirtualCore.vpm.activityInfo(comp, shadow.slot)
        if (info == null) {
            CrashReports.record("Klon etkinliği bulunamadı", null, "Bileşen: ${comp.flattenToShortString()} (slot ${shadow.slot})")
            return true
        }
        real.setExtrasClassLoader(VClient.classLoader)
        intentField.set(holder, real)
        infoField.set(holder, info)
        VClient.pinLoadedApk()              // r.packageInfo aramasi bind'daki LoadedApk'yi bulsun
        ContextWindow.begin()               // ContextImpl ana paket kimligiyle olussun (attach'ten once)
        return true
    }
}
