package com.clonex.engine.nativeio

import com.clonex.engine.core.VirtualPaths

/** libvspace.so koprusu: PLT/GOT tabanli native IO yonlendirme. */
object NativeEngine {
    @Volatile private var loaded = false
    @Volatile private var loadError: Throwable? = null

    @Synchronized
    fun load(): Boolean {
        if (loaded) return true
        return try {
            System.loadLibrary("vspace")
            loaded = true
            true
        } catch (t: Throwable) {
            loadError = t
            false
        }
    }

    val error: Throwable? get() = loadError

    /** Kurallari yukler, mevcut ve gelecekteki tum modullerde hook'lari kurar. Degisen GOT slot sayisini dondurur. */
    fun activate(rules: List<RedirectRule>): Int {
        if (!load()) return -1
        val flat = ArrayList<String>(rules.size * 2)
        for (r in rules) { flat.add(r.from); flat.add(r.to) }
        nativeInit(flat.toTypedArray())
        return nativeEnable()
    }

    fun redirect(path: String): String? = if (loaded) nativeRedirect(path) else null

    data class Stats(val redirects: Long, val hookedSymbols: Long, val patchedSlots: Long)

    fun stats(): Stats? {
        if (!loaded) return null
        val s = nativeStats()
        return Stats(s[0], s[1], s[2])
    }

    val isActive: Boolean get() = loaded && nativeIsEnabled()

    /** Native sinyal çökmelerini (SIGSEGV/SIGABRT/SIGBUS/SIGFPE/SIGILL/SIGSYS) [logPath] dosyasına yazar. */
    fun installCrashHandler(logPath: String, processName: String): Boolean =
        load() && nativeInstallCrashHandler(logPath, processName)

    /** /proc/self/cmdline okumalari [name] donsun (klonun gercek surec adi). */
    fun setProcessName(name: String) { if (load()) nativeSetProcessName(name) }

    @JvmStatic private external fun nativeSetProcessName(name: String)
    @JvmStatic private external fun nativeInstallCrashHandler(logPath: String, processName: String): Boolean
    @JvmStatic private external fun nativeInit(rules: Array<String>): Int
    @JvmStatic private external fun nativeEnable(): Int
    @JvmStatic private external fun nativeRedirect(path: String): String?
    @JvmStatic private external fun nativeStats(): LongArray
    @JvmStatic private external fun nativeIsEnabled(): Boolean
}

data class RedirectRule(val from: String, val to: String)

/** Bir (hedef paket, slot) icin native yonlendirme kurallarini uretir. Saf Kotlin: JVM'de test edilir. */
object RuleBuilder {
    fun build(paths: VirtualPaths, slot: Int, pkg: String): List<RedirectRule> {
        val data = paths.guestData(slot, pkg).path
        val ext = paths.guestExternal(slot, pkg).path
        val base = paths.guestBase(slot, pkg).path
        val rules = ArrayList<RedirectRule>()
        val internal = listOf(
            "/data/data/$pkg", "/data/user/0/$pkg", "/data/user_de/0/$pkg", "/data/user/10/$pkg", "/data/user_de/10/$pkg"
        )
        internal.forEach { rules.add(RedirectRule(it, data)) }
        // Acik kural: OpenGL/HWUI shader disk onbellegi (/data/user_de/0/<pkg>/code_cache) sanal code_cache'e gider.
        rules.add(RedirectRule("/data/user_de/0/$pkg/code_cache", "$data/code_cache"))
        val externalRoots = listOf("/sdcard", "/storage/emulated/0", "/storage/self/primary", "/mnt/sdcard", "/mnt/user/0/primary")
        for (root in externalRoots) {
            rules.add(RedirectRule("$root/Android/data/$pkg", "$ext/data"))
            rules.add(RedirectRule("$root/Android/obb/$pkg", "$ext/obb"))
            rules.add(RedirectRule("$root/Android/media/$pkg", "$ext/media"))
        }
        // Sanal kok icindeki yollar tekrar yonlendirilmez (kurallar yalnizca gercek on eklere uygulanir).
        check(rules.none { it.from.startsWith(base) })
        return rules
    }
}
