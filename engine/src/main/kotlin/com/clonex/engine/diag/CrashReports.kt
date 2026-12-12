package com.clonex.engine.diag

import android.os.Build
import android.os.Process
import com.clonex.engine.VirtualCore
import com.clonex.engine.client.VClient
import com.clonex.engine.compat.HiddenApi
import com.clonex.engine.nativeio.NativeEngine
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.TimeUnit

/**
 * Sanal sureclerde (:v0..:v7) olusan hatalari sessiz birakmaz: rapor dosyasina yazar; ana uygulama
 * (CloneXApp arayuzu) bu dosyayi okuyup Turkce "Klon Baslatma Tanilama Raporu" diyaloguyla gosterir.
 */
object CrashReports {
    private val store by lazy { ReportStore(File(VirtualCore.paths.stateDir, "reports")) }
    private fun statusFile(index: Int) = File(VirtualCore.paths.stateDir, "status_$index.txt")

    fun latest(): ReportStore.Report? = try { store.latest() } catch (_: Throwable) { null }
    fun latestTime(): Long = try { store.latestTime() } catch (_: Throwable) { 0L }
    fun dismissAll() { try { store.dismissAll() } catch (_: Throwable) {} }

    /** Sanal surecin acilis durumu (gizli API, kanca hatalari) — rapora eklenir. */
    fun writeStatus(lines: List<String>) {
        if (VirtualCore.stubIndex < 0) return
        try { statusFile(VirtualCore.stubIndex).writeText(lines.joinToString("\n")) } catch (_: Throwable) {}
    }

    fun record(stage: String, t: Throwable?, extra: String = "") {
        try { store.write(build(stage, t, extra)) } catch (_: Throwable) {}
    }

    /** Ana surecte, klon bir sure sonra baglanmadiysa. */
    fun recordTimeout(pkg: String, slot: Int, index: Int) {
        val status = try { statusFile(index).takeIf { it.exists() }?.readText() } catch (_: Throwable) { null }
        val text = build(
            "Zaman aşımı: sanal süreç klona bağlanmadı", null,
            "Klon: $pkg #$slot (sanal süreç :v$index)\n" +
                "Süreç, stub etkinlik başlatıldığı hâlde 25 sn içinde bağlanmadı. Olası nedenler: stub etkinlik açılmadan kapandı, " +
                "ActivityThread yaması uygulanamadı veya bağlama sırasında hata oluştu.\n" +
                "Sanal süreç durumu:\n${status ?: "(durum dosyası yok: sanal süreç hiç başlamamış olabilir)"}",
            mainProcess = true,
        )
        try { store.write(text) } catch (_: Throwable) {}
    }

    private fun build(stage: String, t: Throwable?, extra: String, mainProcess: Boolean = false): String {
        val sb = StringBuilder()
        sb.appendLine("Aşama: $stage")
        sb.appendLine("Zaman: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
        sb.appendLine("Cihaz: ${Build.MANUFACTURER} ${Build.MODEL} · SDK ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE}) · ${Build.SUPPORTED_ABIS.firstOrNull()}")
        sb.appendLine("Süreç: ${VirtualCore.processName} (pid ${Process.myPid()})")
        if (!mainProcess) {
            sb.appendLine("Klon: ${VClient.pkg ?: "(bağlı değil)"} #${VClient.slot}")
            sb.appendLine("Gizli API: ${if (HiddenApi.isReady) "hazır" else "HAZIR DEĞİL (${HiddenApi.error ?: "bilinmiyor"})"} · native: ${if (NativeEngine.load()) "yüklü" else "yüklenemedi: ${NativeEngine.error}"}")
            if (VClient.spoofReport.isNotEmpty()) sb.appendLine("Spoof: ${VClient.spoofReport}")
        }
        if (extra.isNotBlank()) { sb.appendLine(); sb.appendLine(extra) }
        if (t != null) {
            sb.appendLine(); sb.appendLine("Hata: ${t.javaClass.name}: ${t.message}")
            val sw = StringWriter(); t.printStackTrace(PrintWriter(sw))
            sb.appendLine(sw.toString().lines().take(40).joinToString("\n"))
        }
        val log = logcatTail()
        if (log.isNotBlank()) { sb.appendLine(); sb.appendLine("Son günlük satırları:"); sb.appendLine(log) }
        return sb.toString()
    }

    /** Ayni UID'li surecler birbirinin logcat satirlarini okuyabilir. */
    private fun logcatTail(): String = try {
        val p = ProcessBuilder("logcat", "-d", "-t", "600").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readLines()
        p.waitFor(2, TimeUnit.SECONDS); p.destroy()
        val keys = listOf("VClient", "ATHook", "AmsHook", "PmHook", "HookInstaller", "VService", "SvcHooks", "AndroidRuntime", "VSpace", "ActivityThread", "ActivityTaskManager")
        out.filter { l -> keys.any { l.contains(it) } && (l.contains(" E ") || l.contains(" W ") || l.contains(" I ")) }.takeLast(40).joinToString("\n")
    } catch (_: Throwable) { "" }

    /** :vN surecinde yakalanmayan her istisnayi once rapora yaz, sonra varsayilan isleyiciye devret. */
    fun installUncaughtHandler() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e ->
            try { record("Çökme (iş parçacığı: ${th.name})", e) } catch (_: Throwable) {}
            prev?.uncaughtException(th, e)
        }
    }
}
