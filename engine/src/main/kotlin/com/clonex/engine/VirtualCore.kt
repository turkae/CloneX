package com.clonex.engine

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import com.clonex.engine.client.HookInstaller
import com.clonex.engine.compat.DexGuard
import com.clonex.engine.compat.ModernAndroid
import com.clonex.engine.diag.CrashReports
import com.clonex.engine.compat.HiddenApi
import com.clonex.engine.core.CloneInstance
import com.clonex.engine.core.CloneSettings
import com.clonex.engine.core.InstanceStore
import com.clonex.engine.core.ProcessTable
import com.clonex.engine.core.VirtualPaths
import com.clonex.engine.intent.IntentRewriter
import com.clonex.engine.nativeio.NativeEngine
import com.clonex.engine.pm.VAppInstaller
import com.clonex.engine.pm.VAppMeta
import com.clonex.engine.pm.VPackageManager
import com.clonex.engine.stub.StubNames
import com.clonex.engine.client.ThemeProbe
import java.io.File

/**
 * Sanallastirma cekirdegi. Her surecte (ana + :v0..:v7) Application.attachBaseContext icinde
 * VirtualCore.init(base) cagrilmalidir; kancalar yalnizca sanal (:vN) surecte kurulur.
 */
object VirtualCore {
    enum class ProcessKind { MAIN, STUB, OTHER }

    lateinit var context: Context private set
    lateinit var hostPackage: String private set
    lateinit var processName: String private set
    lateinit var paths: VirtualPaths private set
    lateinit var store: InstanceStore private set
    lateinit var vpm: VPackageManager private set
    lateinit var processes: ProcessTable private set

    var hostUid: Int = 0; private set
    var stubIndex: Int = -1; private set
    var kind: ProcessKind = ProcessKind.OTHER; private set
    @Volatile private var initialized = false

    val isStubProcess get() = kind == ProcessKind.STUB
    val isMainProcess get() = kind == ProcessKind.MAIN

    /** Application.attachBaseContext icinden, mumkun olan en erken anda cagrilir. */
    @Synchronized
    fun init(base: Context) {
        if (initialized) return
        HiddenApi.init()
        context = base
        hostPackage = base.packageName
        hostUid = Process.myUid()
        processName = readProcessName()
        paths = VirtualPaths(File(base.applicationInfo.dataDir))
        paths.stateDir.mkdirs()
        store = InstanceStore(paths.instancesFile)
        vpm = VPackageManager(base, paths, store)
        processes = ProcessTable(paths.processTableFile, paths.processLockFile)
        val idx = StubNames.processIndex(processName, hostPackage)
        stubIndex = idx ?: -1
        kind = when {
            idx != null -> ProcessKind.STUB
            processName == hostPackage -> ProcessKind.MAIN
            else -> ProcessKind.OTHER
        }
        initialized = true
        if (kind == ProcessKind.MAIN) CrashReports.installUncaughtHandler()
        if (kind == ProcessKind.STUB) {
            CrashReports.installUncaughtHandler()
            CrashReports.installNativeHandler()
            HookInstaller.installAll()
            CrashReports.writeStatus(listOf(
                "SDK=${android.os.Build.VERSION.SDK_INT}",
                "HiddenApi=${HiddenApi.isReady} ${HiddenApi.error ?: ""}",
                "Kanca hataları=${HookInstaller.failures}",
            ))
        }
    }

    private fun readProcessName(): String = try {
        File("/proc/self/cmdline").readBytes().let { b ->
            val end = b.indexOf(0.toByte()).let { if (it < 0) b.size else it }
            String(b, 0, end)
        }
    } catch (_: Throwable) { context.packageName }

    // ------------------------------------------------------------------ Klon yonetimi

    /** Uygulamayi sanal depoya kurar (yoksa) ve yeni bir klon yuvasi olusturur. */
    @Synchronized
    fun addClone(pkg: String, slot: Int? = null): CloneInstance {
        val meta = vpm.meta(pkg)
        if (meta == null || !paths.baseApk(pkg).exists()) {
            VAppInstaller.install(context, paths, pkg)
            vpm.invalidate(pkg)
        }
        val s = slot ?: store.nextFreeSlot(pkg)
        val inst = CloneInstance(pkg, s)
        store.add(inst)
        paths.prepareGuestDirs(s, pkg)
        return inst
    }

    /** Kaynak uygulama guncellendiyse sanal kopyayi tazeler (veriler korunur). */
    @Synchronized
    fun updateApp(pkg: String): VAppMeta {
        val m = VAppInstaller.install(context, paths, pkg)
        vpm.invalidate(pkg)
        return m
    }

    @Synchronized
    fun removeClone(pkg: String, slot: Int) {
        killClone(pkg, slot)
        File(paths.spaceDir(slot), pkg).deleteRecursively()
        store.remove(pkg, slot)
        processes.snapshot().firstOrNull { it?.pkg == pkg && it.slot == slot }?.let { processes.release(it.index) }
        if (store.all().none { it.pkg == pkg }) {
            VAppInstaller.uninstall(paths, pkg)
            vpm.invalidate(pkg)
        }
    }

    fun instances(): List<CloneInstance> = store.all()

    fun settings(pkg: String, slot: Int): CloneSettings = CloneSettings.load(paths.settingsFile(slot, pkg))

    fun updateSettings(pkg: String, slot: Int, s: CloneSettings) {
        CloneSettings.save(paths.settingsFile(slot, pkg), s)
    }

    // ------------------------------------------------------------------ Surec yonetimi

    /**
     * Sanal surec canli mi? Surec adina (cmdline) BAKILMAZ: klon baglaninca /proc/<pid>/cmdline klonun paket adina
     * cevrilir (Meta surec adi denetimi icin). Bunun yerine /proc/<pid> sahibi ayni UID ve surec zombi degil mi diye bakilir.
     */
    fun isPidAlive(pid: Int): Boolean {
        if (pid <= 0) return false
        return try {
            val st = android.system.Os.stat("/proc/$pid")
            if (st.st_uid != hostUid) return false
            val stat = File("/proc/$pid/stat").readText()
            val state = stat.substringAfterLast(')').trim().firstOrNull()
            state != null && state != 'Z' && state != 'X'
        } catch (_: Throwable) { false }
    }

    /** (pkg, slot) icin bir sanal surec dizini ayirir; gerekirse en az kullanilan surec sonlandirilir. */
    fun ensureProcess(pkg: String, slot: Int): Int {
        val a = processes.acquire(pkg, slot, ::isPidAlive)
        if (a.evictedPid > 0) Process.killProcess(a.evictedPid)
        return a.index
    }

    fun isRunning(pkg: String, slot: Int): Boolean {
        val e = processes.lookup(pkg, slot) ?: return false
        return isPidAlive(e.pid)
    }

    /** Kullanıcı bu klonu açtı: arka plan tetikleyicileri (alarm/push/job/yayın) artık süreci başlatabilir. */
    fun arm(pkg: String, slot: Int) {
        try { val f = paths.armedFile(pkg, slot); f.parentFile?.mkdirs(); f.createNewFile() } catch (_: Throwable) {}
    }
    fun disarm(pkg: String, slot: Int) { try { paths.armedFile(pkg, slot).delete() } catch (_: Throwable) {} }
    fun disarmAll() { try { paths.armedDir.listFiles()?.forEach { it.delete() } } catch (_: Throwable) {} }
    fun isArmed(pkg: String, slot: Int): Boolean = paths.armedFile(pkg, slot).exists()

    /** Klonu zorla durdurur; ana uygulama ve diger klonlar etkilenmez. */
    fun killClone(pkg: String, slot: Int) {
        disarm(pkg, slot)
        val e = processes.lookup(pkg, slot) ?: return
        if (e.pid > 0) Process.killProcess(e.pid)
        processes.release(e.index)
    }

    fun killAll() {
        disarmAll()
        processes.snapshot().filterNotNull().forEach { if (it.pid > 0) Process.killProcess(it.pid) }
        processes.clear()
    }

    data class RunningClone(val index: Int, val pkg: String, val slot: Int, val pid: Int, val pssKb: Int)

    /** Calisan sanal surecler ve her birinin RAM (PSS) kullanimi. */
    fun runningClones(): List<RunningClone> {
        val live = processes.snapshot().filterNotNull().filter { isPidAlive(it.pid) }
        if (live.isEmpty()) return emptyList()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = try { am.getProcessMemoryInfo(live.map { it.pid }.toIntArray()) } catch (_: Throwable) { null }
        return live.mapIndexed { i, e -> RunningClone(e.index, e.pkg, e.slot, e.pid, mem?.getOrNull(i)?.totalPss ?: 0) }
    }

    // ------------------------------------------------------------------ Baslatma

    /** Klonu baslatir. Basarisizsa nedenini mesaj olarak dondurur, basariliysa null. */
    fun launch(pkg: String, slot: Int, from: Context = context): String? {
        if (!vpm.isInstalled(pkg, slot)) return "Klon kurulu degil"
        val launch = vpm.launchIntent(pkg) ?: return "Baslatilabilir etkinlik bulunamadi"
        val info = vpm.activityInfo(launch.component!!, slot) ?: return "Etkinlik bilgisi okunamadi"
        paths.prepareGuestDirs(slot, pkg)
        arm(pkg, slot)
        val idx = ensureProcess(pkg, slot)
        val stub = IntentRewriter.toStubActivity(hostPackage, launch, info, slot, idx, ThemeProbe.isTranslucent(context, info))
        stub.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        watchLaunch(pkg, slot, idx)
        return try {
            val opts = ModernAndroid.balOptions()
            if (opts != null) from.startActivity(stub, opts) else from.startActivity(stub)
            null
        } catch (t: Throwable) {
            CrashReports.record("Stub etkinliği başlatılamadı (startActivity)", t, "Klon: $pkg #$slot, süreç :v$idx")
            t.message ?: t.javaClass.simpleName
        }
    }

    /**
     * Süreç tablosu girdisi kaybolmuş/bayatlamışsa: aynı UID'de, cmdline'ı klon paket adına çevrilmiş canlı süreci bulur
     * (başka bir girdiye ait olmayan). Bulursa girdiyi onarır.
     */
    private fun healProcessEntry(pkg: String, slot: Int, idx: Int): Int {
        try {
            val taken = processes.snapshot().filterNotNull().filter { it.index != idx }.map { it.pid }.toSet()
            for (d in File("/proc").listFiles().orEmpty()) {
                val pid = d.name.toIntOrNull() ?: continue
                if (pid in taken || pid == Process.myPid()) continue
                try {
                    if (android.system.Os.stat("/proc/$pid").st_uid != hostUid) continue
                    val cmd = File("/proc/$pid/cmdline").readText().substringBefore('\u0000')
                    if (cmd == pkg && isPidAlive(pid)) {
                        processes.registerPid(idx, pkg, slot, pid)
                        return pid
                    }
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
        return 0
    }

    /**
     * Ana süreç gözcüsü: (1) :vN klona bağlanıp pid kaydedene kadar bekler (25 sn aşılırsa zaman aşımı raporu),
     * (2) süreç başladıktan sonraki 5 sn içinde ölürse çökme raporu üretir (Java/native kayıt + sistem çıkış bilgisi).
     */
    private fun watchLaunch(pkg: String, slot: Int, idx: Int) {
        val t0 = System.currentTimeMillis()
        Thread({
            try {
                var pid = 0
                var seenAt = 0L
                while (System.currentTimeMillis() - t0 < 25_000) {
                    val e = processes.lookup(pkg, slot)
                    if (e != null && e.pid > 0 && File("/proc/${e.pid}").exists()) { pid = e.pid; seenAt = System.currentTimeMillis(); break }
                    if (System.currentTimeMillis() - t0 > 3_000) {
                        val h = healProcessEntry(pkg, slot, idx)
                        if (h > 0) { pid = h; seenAt = System.currentTimeMillis(); break }
                    }
                    Thread.sleep(100)
                }
                if (pid == 0) {
                    if (CrashReports.latestTime() < t0) CrashReports.recordTimeout(pkg, slot, idx)
                    return@Thread
                }
                val window = 5_000L
                while (System.currentTimeMillis() - seenAt < window) {
                    if (!File("/proc/$pid").exists()) {
                        val alive = System.currentTimeMillis() - seenAt
                        // Java işleyicisi zaten rapor yazdıysa onu bozma; yoksa tam çökme raporu üret.
                        Thread.sleep(300)
                        if (CrashReports.latestTime() < t0) CrashReports.recordEarlyDeath(pkg, slot, idx, pid, t0, alive)
                        return@Thread
                    }
                    Thread.sleep(100)
                }
            } catch (_: Throwable) {}
        }, "clonex-launch-watch").apply { isDaemon = true }.start()
    }

    /** Oturumu kapatmadan onbellegi temizler (cache, code_cache, harici cache). */
    fun clearCache(pkg: String, slot: Int): Long {
        var freed = 0L
        val data = paths.guestData(slot, pkg)
        val ext = paths.guestExternal(slot, pkg)
        for (d in listOf(File(data, "cache"), File(data, "code_cache"), File(ext, "data/cache"))) {
            if (!d.exists()) continue
            d.listFiles()?.forEach { f ->
                freed += f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                if (f.extension.lowercase() in setOf("dex", "odex", "vdex", "oat", "art", "jar")) DexGuard.unprotect(f)
                f.deleteRecursively()
            }
        }
        return freed
    }

    /** Klonun tum verilerini siler (uygulama sanal depoda kalir). */
    fun resetData(pkg: String, slot: Int) {
        killClone(pkg, slot)
        paths.guestBase(slot, pkg).listFiles()?.forEach { if (it.name != "clone_settings.properties") it.deleteRecursively() }
        paths.prepareGuestDirs(slot, pkg)
    }

    // ------------------------------------------------------------------ Tanilama

    data class Diagnostics(
        val sdk: Int, val abi: String, val is64: Boolean,
        val hiddenApiReady: Boolean, val nativeLoaded: Boolean, val nativeActive: Boolean,
        val nativeStats: NativeEngine.Stats?, val processKind: ProcessKind, val processName: String,
        val cloneCount: Int, val runningCount: Int, val poolSize: Int,
    )

    fun diagnostics() = Diagnostics(
        sdk = Build.VERSION.SDK_INT, abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(), is64 = Process.is64Bit(),
        hiddenApiReady = HiddenApi.isReady, nativeLoaded = NativeEngine.load(), nativeActive = NativeEngine.isActive,
        nativeStats = NativeEngine.stats(), processKind = kind, processName = processName,
        cloneCount = store.all().size, runningCount = runningClones().size, poolSize = StubNames.POOL,
    )
}
