package com.clonex.engine.hook

import android.content.ComponentName
import android.content.Intent
import com.clonex.engine.VirtualCore
import com.clonex.engine.client.ThemeProbe
import com.clonex.engine.client.VClient
import com.clonex.engine.intent.IntentRewriter

/** Klon -> sistem yonundeki Intent'leri, hedef bir klon bileseniyse stub bilesene cevirir. Eslesme yoksa null. */
object Rewrites {
    private val host get() = VirtualCore.hostPackage

    fun activity(intent: Intent): Intent? {
        if (!VClient.isActive || IntentRewriter.isStubIntent(intent)) return null
        val slot = VClient.slot
        val info = VirtualCore.vpm.resolveActivity(intent, slot) ?: return null
        val real = Intent(intent).setComponent(ComponentName(info.packageName, info.name))
        VirtualCore.arm(info.packageName, slot)   // klon içinden başka klona etkinlik geçişi kullanıcı eylemidir
        val idx = VirtualCore.ensureProcess(info.packageName, slot)
        return IntentRewriter.toStubActivity(host, real, info, slot, idx, ThemeProbe.isTranslucent(VirtualCore.context, info))
    }

    fun service(intent: Intent, cmd: String): Intent? {
        if (!VClient.isActive || IntentRewriter.isStubIntent(intent)) return null
        val slot = VClient.slot
        val info = VirtualCore.vpm.resolveService(intent, slot) ?: return null
        // Başka bir klonun servisi: o klon çalışmıyorsa kendiliğinden başlatma.
        if (info.packageName != VClient.pkg && !VirtualCore.isRunning(info.packageName, slot)) return null
        val real = Intent(intent).setComponent(ComponentName(info.packageName, info.name))
        val idx = VirtualCore.ensureProcess(info.packageName, slot)
        return IntentRewriter.toStubService(host, real, info, slot, idx, cmd)
    }

    /** Yalnizca acik (explicit) receiver hedefleri stub'a cevrilir. */
    fun receiver(intent: Intent): Intent? {
        if (!VClient.isActive || IntentRewriter.isStubIntent(intent) || intent.component == null) return null
        val slot = VClient.slot
        val info = VirtualCore.vpm.receiverInfo(intent.component!!, slot) ?: return null
        if (info.packageName != VClient.pkg && !VirtualCore.isRunning(info.packageName, slot)) return null
        val real = Intent(intent)
        val idx = VirtualCore.ensureProcess(info.packageName, slot)
        return IntentRewriter.toStubReceiver(host, real, info, slot, idx)
    }

    /**
     * Ortuk yayinlar: klon paketine `setPackage` edilmisse ana pakete cevrilir; ayrica calisan klon surecindeki
     * eslesen manifest receiver'lari stub uzerinden ek olarak tetiklenir.
     */
    fun implicitBroadcastExtras(intent: Intent): List<Intent> {
        if (!VClient.isActive || IntentRewriter.isStubIntent(intent) || intent.component != null) return emptyList()
        val slot = VClient.slot
        val out = ArrayList<Intent>()
        for (info in VirtualCore.vpm.queryReceivers(intent, slot)) {
            val running = VirtualCore.processes.lookup(info.packageName, slot) ?: continue
            if (!VirtualCore.isPidAlive(running.pid)) continue
            val real = Intent(intent).setComponent(ComponentName(info.packageName, info.name))
            out.add(IntentRewriter.toStubReceiver(host, real, info, slot, running.index))
        }
        return out
    }

    fun fixPackage(intent: Intent): Intent {
        val guest = VClient.pkg ?: return intent
        return if (intent.`package` == guest && intent.component == null) Intent(intent).setPackage(host) else intent
    }
}
