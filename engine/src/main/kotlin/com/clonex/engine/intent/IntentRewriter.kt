package com.clonex.engine.intent

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import com.clonex.engine.stub.StubNames

/**
 * Gercek hedef bilesen <-> StubActivity/StubService/StubReceiver arasi cift yonlu Intent yeniden yazimi.
 * Gercek intent, stub intent'in icine EXTRA_TARGET olarak gomulur; stub tarafinda acilir.
 */
object IntentRewriter {
    const val EXTRA_TARGET = "_vs_target"
    const val EXTRA_PKG = "_vs_pkg"
    const val EXTRA_SLOT = "_vs_slot"
    const val EXTRA_CMD = "_vs_cmd"
    const val CMD_STOP = "stop"
    const val CMD_START = "start"
    const val CMD_BIND = "bind"

    class Shadow(val target: Intent, val pkg: String, val slot: Int, val cmd: String?)

    private val GRANT_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION

    private fun embed(stub: Intent, real: Intent, pkg: String, slot: Int, id: String) {
        stub.putExtra(EXTRA_TARGET, real)
        stub.putExtra(EXTRA_PKG, pkg)
        stub.putExtra(EXTRA_SLOT, slot)
        if (real.flags and GRANT_FLAGS != 0) {
            // URI izinleri sistem tarafinda stub intent uzerinden verilir.
            stub.data = real.data
            stub.clipData = real.clipData
        } else {
            // Farkli klon bilesenleri PendingIntent / gorev kaydinda ayni stub'a indirgenmesin (filterEquals).
            stub.data = Uri.parse("vs://$slot/$pkg/$id")
        }
    }

    fun toStubActivity(hostPkg: String, real: Intent, info: ActivityInfo, slot: Int, procIndex: Int, translucent: Boolean): Intent {
        val mode = StubNames.ActivityMode.of(info.launchMode, translucent)
        val stub = Intent()
        stub.component = ComponentName(hostPkg, StubNames.activity(procIndex, mode))
        stub.flags = real.flags
        embed(stub, real, info.packageName, slot, info.name)
        return stub
    }

    /** Servis stub intent'i. data URI, AMS'in farkli guest servisleri ayni baglanti kaydina indirgemesini engeller (filterEquals). */
    fun toStubService(hostPkg: String, real: Intent, info: ServiceInfo, slot: Int, procIndex: Int, cmd: String): Intent {
        val stub = Intent()
        stub.component = ComponentName(hostPkg, StubNames.service(procIndex))
        stub.putExtra(EXTRA_CMD, cmd)
        embed(stub, real, info.packageName, slot, info.name)
        stub.data = Uri.parse("vs://$slot/${info.packageName}/${info.name}") // bind kaydi icin her zaman benzersiz
        return stub
    }

    fun toStubReceiver(hostPkg: String, real: Intent, info: ActivityInfo, slot: Int, procIndex: Int): Intent {
        val stub = Intent()
        stub.component = ComponentName(hostPkg, StubNames.receiver(procIndex))
        stub.flags = real.flags
        stub.action = real.action
        embed(stub, real, info.packageName, slot, info.name)
        return stub
    }

    fun isStubIntent(i: Intent?): Boolean = i != null && i.hasExtra(EXTRA_TARGET)

    @Suppress("DEPRECATION")
    fun unwrap(stub: Intent?, loader: ClassLoader? = null): Shadow? {
        if (stub == null || !stub.hasExtra(EXTRA_TARGET)) return null
        stub.setExtrasClassLoader(loader ?: IntentRewriter::class.java.classLoader)
        val target: Intent? = try {
            if (Build.VERSION.SDK_INT >= 33) stub.getParcelableExtra(EXTRA_TARGET, Intent::class.java)
            else stub.getParcelableExtra(EXTRA_TARGET)
        } catch (_: Throwable) { null }
        val pkg = stub.getStringExtra(EXTRA_PKG) ?: return null
        if (target == null) return null
        return Shadow(target, pkg, stub.getIntExtra(EXTRA_SLOT, 1), stub.getStringExtra(EXTRA_CMD))
    }
}
