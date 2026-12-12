package com.clonex.engine.compat

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build

/** Android 12+ PendingIntent ve Android 13/14+ registerReceiver kurallari icin yardimcilar. */
object ModernAndroid {
    const val RECEIVER_EXPORTED = 0x2
    const val RECEIVER_NOT_EXPORTED = 0x4

    /** FLAG_IMMUTABLE/FLAG_MUTABLE belirtilmemisse eski davranisi koruyan FLAG_MUTABLE ekler (SDK >= 31). */
    fun fixPendingIntentFlags(flags: Int): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return flags
        val declared = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_MUTABLE
        return if (flags and declared != 0) flags else flags or PendingIntent.FLAG_MUTABLE
    }

    /** Verilen flags icinde export bayragi yoksa RECEIVER_EXPORTED ekler (SDK >= 33). */
    fun fixReceiverFlags(flags: Int, exported: Boolean = true): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return flags
        val declared = RECEIVER_EXPORTED or RECEIVER_NOT_EXPORTED
        if (flags and declared != 0) return flags
        return flags or (if (exported) RECEIVER_EXPORTED else RECEIVER_NOT_EXPORTED)
    }

    /** Surumden bagimsiz guvenli registerReceiver. */
    fun registerReceiver(ctx: Context, r: BroadcastReceiver, f: IntentFilter, exported: Boolean = true): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            ctx.registerReceiver(r, f, if (exported) Context.RECEIVER_EXPORTED else Context.RECEIVER_NOT_EXPORTED)
        else ctx.registerReceiver(r, f)

    /** startForegroundService / startService secimi (O+). */
    fun startService(ctx: Context, intent: Intent, foreground: Boolean) {
        if (foreground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(intent)
        else ctx.startService(intent)
    }

    /**
     * Android 14+ arka plan etkinlik baslatma (BAL) kisitini asmak icin ActivityOptions paketi.
     * SDK < 34 icin bos secenek; hata olursa null (cagiran seceneksiz devam eder).
     */
    fun balOptions(): android.os.Bundle? = try {
        val o = android.app.ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 34) {
            for (m in listOf("setPendingIntentBackgroundActivityStartMode", "setPendingIntentCreatorBackgroundActivityStartMode")) {
                try {
                    val mode = android.app.ActivityOptions::class.java.getField("MODE_BACKGROUND_ACTIVITY_START_ALLOWED").getInt(null)
                    android.app.ActivityOptions::class.java.getMethod(m, Int::class.javaPrimitiveType).invoke(o, mode)
                } catch (_: Throwable) {}
            }
        }
        o.toBundle()
    } catch (_: Throwable) { null }
}
