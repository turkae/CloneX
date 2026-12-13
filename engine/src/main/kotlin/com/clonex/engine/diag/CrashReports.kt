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

    fun latest(): ReportStore.Report? = try { store.combined() } catch (_: Throwable) { null }
    fun latestTime(): Long = try { store.latestTime() } catch (_: Throwable) { 0L }
    /** Ayarlar > Hata Raporları: tüm kayıtlı raporlar (yeniden eskiye) + uyarılar, kopyalanabilir tek metin. */
    fun history(): String = try {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        val sb = StringBuilder()
        val reports = store.all()
        sb.appendLine("CloneX hata günlüğü · ${reports.size} rapor")
        for ((i, r) in reports.withIndex()) {
            sb.appendLine("\n########## Rapor ${i + 1}/${reports.size} · ${fmt.format(java.util.Date(r.time))} ##########")
            sb.appendLine(r.text.take(12_000))
        }
        val w = File(VirtualCore.paths.stateDir, "warnings.log").takeIf { it.exists() }?.readText()?.takeLast(12_000).orEmpty()
        if (w.isNotBlank()) { sb.appendLine("\n########## Uyarılar (ölümcül olmayan) ##########"); sb.appendLine(w) }
        if (reports.isEmpty() && w.isBlank()) sb.appendLine("\nKayıtlı hata yok.")
        sb.toString()
    } catch (t: Throwable) { "Günlük okunamadı: $t" }

    fun historyCount(): Int = try { store.all().size } catch (_: Throwable) { 0 }

    fun clearHistory() {
        dismissAll()
        try { File(VirtualCore.paths.stateDir, "warnings.log").delete() } catch (_: Throwable) {}
    }

    fun dismissAll() { try { store.dismissAll() } catch (_: Throwable) {} }

    /** Sanal surecin acilis durumu (gizli API, kanca hatalari) — rapora eklenir. */
    fun writeStatus(lines: List<String>) {
        if (VirtualCore.stubIndex < 0) return
        try { statusFile(VirtualCore.stubIndex).writeText(lines.joinToString("\n")) } catch (_: Throwable) {}
    }

    /** Ölümcül olmayan sorunlar: açılır pencere göstermez; sonraki çökme raporlarına eklenir. */
    fun warn(text: String) {
        try {
            val f = File(VirtualCore.paths.stateDir, "warnings.log")
            if (f.exists() && f.length() > 60_000) f.writeText(f.readText().takeLast(30_000))
            f.appendText("[${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())}] $text\n")
        } catch (_: Throwable) {}
    }

    private fun warningsTail(): String = try {
        File(VirtualCore.paths.stateDir, "warnings.log").takeIf { it.exists() }?.readText()?.takeLast(3_000).orEmpty()
    } catch (_: Throwable) { "" }

    fun appendStatus(lines: List<String>) {
        if (VirtualCore.stubIndex < 0) return
        try { statusFile(VirtualCore.stubIndex).appendText("\n" + lines.joinToString("\n")) } catch (_: Throwable) {}
    }

    const val TITLE_START = "Klon Başlatma Tanılama Raporu"
    const val TITLE_STALL = "Klon Donma Tanılama Raporu"
    const val TITLE_CRASH = "Klon Çökme Tanılama Raporu"

    /** Java ve native çökmelerin ortak yazıldığı dosya (filesDir/last_clone_crash.log). */
    fun crashLogFile(): File = File(VirtualCore.context.filesDir, "last_clone_crash.log")

    fun record(stage: String, t: Throwable?, extra: String = "") {
        try { store.write(build(stage, t, extra)) } catch (_: Throwable) {}
    }

    /** Çökme niteliğinde (süreç ölümü) rapor: başlık "Klon Çökme Tanılama Raporu". */
    fun recordCrashReport(stage: String, t: Throwable?, extra: String) {
        try { store.write(build(stage, t, extra, title = TITLE_CRASH)) } catch (_: Throwable) {}
    }

    /**
     * Ana süreç: başlatılan :vN süreci [windowMs] dolmadan öldüyse çağrılır. Ortak çökme dosyasındaki ilgili
     * blokları, ApplicationExitInfo (sistemin ölüm nedeni) ve durum dosyasını rapora ekler.
     */
    fun recordEarlyDeath(pkg: String, slot: Int, index: Int, pid: Int, launchedAt: Long, aliveMs: Long) {
        val proc = "${VirtualCore.hostPackage}:v$index"
        val sb = StringBuilder()
        sb.appendLine("Klon: $pkg #$slot (sanal süreç :v$index, pid $pid)")
        sb.appendLine("Süreç başladıktan yaklaşık ${aliveMs} ms sonra kapandı.")
        val blocks = readCrashBlocks(launchedAt, proc)
        if (blocks.isEmpty()) sb.appendLine("\nÇökme dosyasında (last_clone_crash.log) bu süreç için kayıt YOK: Java istisnası veya native sinyal yakalanmadı; süreç dışarıdan (sistem/LMK/seccomp/SIGKILL) öldürülmüş olabilir.")
        else { sb.appendLine("\n--- last_clone_crash.log ---"); sb.appendLine(blocks.joinToString("\n")) }
        sb.appendLine("\n--- Sistem çıkış bilgisi (ApplicationExitInfo) ---")
        sb.appendLine(exitInfo(pid))
        pidLog(pid).takeIf { it.isNotBlank() }?.let { sb.appendLine("\n--- Ölen sürecin günlüğü (pid $pid; istisna başlıkları + E/W/F satırları) ---"); sb.appendLine(it) }
        val status = try { statusFile(index).takeIf { it.exists() }?.readText() } catch (_: Throwable) { null }
        if (!status.isNullOrBlank()) { sb.appendLine("\n--- Sanal süreç durumu ---"); sb.appendLine(status) }
        try { store.write(build("Sanal süreç $aliveMs ms içinde çöktü/kapandı", null, sb.toString(), mainProcess = true, title = TITLE_CRASH)) } catch (_: Throwable) {}
    }

    private fun readCrashBlocks(since: Long, proc: String): List<String> = try {
        val f = crashLogFile()
        if (!f.exists()) emptyList() else {
            val text = f.readText()
            Regex("(?m)^=== CLONEX_CRASH ").split(text).filter { it.isNotBlank() }.map { "=== CLONEX_CRASH $it" }
                .filter { b ->
                    val t = Regex("time=(\\d+)").find(b)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    t >= since - 500 && b.lineSequence().first().contains("proc=$proc ")
                }.map { it.trimEnd().take(6000) }
        }
    } catch (_: Throwable) { emptyList() }

    /** Sistem, süreç ölümünü birkaç yüz ms gecikmeyle kaydeder: kısa süre bekleyip tekrar sorar. */
    private fun exitInfo(pid: Int): String {
        if (Build.VERSION.SDK_INT < 30) return "(SDK < 30: ApplicationExitInfo yok)"
        return try {
            val am = VirtualCore.context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            var list = am.getHistoricalProcessExitReasons(VirtualCore.hostPackage, pid, 1)
            var tries = 0
            while (list.isEmpty() && tries++ < 8) { Thread.sleep(250); list = am.getHistoricalProcessExitReasons(VirtualCore.hostPackage, pid, 1) }
            val e = list.firstOrNull() ?: return "(sistem henüz çıkış kaydı oluşturmadı)"
            val reason = when (e.reason) {
                android.app.ApplicationExitInfo.REASON_CRASH -> "CRASH (Java)"
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE (native sinyal)"
                android.app.ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                android.app.ApplicationExitInfo.REASON_ANR -> "ANR"
                android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF (süreç kendini kapattı)"
                android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
                android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
                android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
                android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
                android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
                android.app.ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
                else -> "reason=${e.reason}"
            }
            "neden: $reason · status/sinyal: ${e.status} · önem: ${e.importance} · açıklama: ${e.description ?: "-"} · süreç: ${e.processName}"
        } catch (t: Throwable) { "(alınamadı: ${t.javaClass.simpleName}: ${t.message})" }
    }

    /** :vN süreci: native sinyal işleyicisini (SIGSEGV/SIGABRT/SIGBUS/…) ortak çökme dosyasına yazacak şekilde kurar. */
    fun installNativeHandler() {
        try {
            if (NativeEngine.load()) NativeEngine.installCrashHandler(crashLogFile().path, VirtualCore.processName)
            else appendStatus(listOf("Native çökme işleyicisi KURULAMADI: libvspace yüklenemedi (${NativeEngine.error})"))
        } catch (t: Throwable) { appendStatus(listOf("Native çökme işleyicisi kurulamadı: ${t.javaClass.simpleName}: ${t.message}")) }
    }

    private fun appendJavaBlock(th: Thread, e: Throwable) {
        try {
            val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
            crashLogFile().appendText(
                "=== CLONEX_CRASH time=${System.currentTimeMillis()} proc=${VirtualCore.processName} pid=${Process.myPid()} kind=JAVA thread=${th.name} ===\n" +
                    "${e.javaClass.name}: ${e.message}\n${sw.toString().lines().take(60).joinToString("\n")}\n",
            )
        } catch (_: Throwable) {}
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

    private fun build(stage: String, t: Throwable?, extra: String, mainProcess: Boolean = false, title: String = TITLE_START): String {
        val sb = StringBuilder()
        sb.appendLine(title)
        if (t != null) sb.append(rootCauseSummary(t))
        sb.appendLine("Aşama: $stage")
        sb.appendLine("Zaman: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())}")
        sb.appendLine("Cihaz: ${Build.MANUFACTURER} ${Build.MODEL} · SDK ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE}) · ${Build.SUPPORTED_ABIS.firstOrNull()}")
        sb.appendLine("Sürüm: ${try { VirtualCore.context.packageManager.getPackageInfo(VirtualCore.context.packageName, 0).versionName } catch (_: Throwable) { "?" }}")
        sb.appendLine("Süreç: ${VirtualCore.processName} (pid ${Process.myPid()})")
        if (!mainProcess) {
            sb.appendLine("Klon: ${VClient.pkg ?: "(bağlı değil)"} #${VClient.slot}")
            sb.appendLine("Gizli API: ${if (HiddenApi.isReady) "hazır" else "HAZIR DEĞİL (${HiddenApi.error ?: "bilinmiyor"})"} · native: ${if (NativeEngine.load()) "yüklü" else "yüklenemedi: ${NativeEngine.error}"}")
            if (VClient.spoofReport.isNotEmpty()) sb.appendLine("Spoof: ${VClient.spoofReport}")
        }
        if (extra.isNotBlank()) { sb.appendLine(); sb.appendLine(extra) }
        if (!mainProcess && VClient.compatNotes.isNotEmpty()) { sb.appendLine(); sb.appendLine("Uyumluluk notları: ${VClient.compatNotes}") }
        warningsTail().takeIf { it.isNotBlank() && !mainProcess }?.let { sb.appendLine(); sb.appendLine("Önceki uyarılar:"); sb.appendLine(it) }
        if (t != null) {
            sb.appendLine(); sb.appendLine("Hata: ${t.javaClass.name}: ${t.message}")
            val sw = StringWriter(); t.printStackTrace(PrintWriter(sw))
            sb.appendLine(sw.toString().lines().take(120).joinToString("\n"))
        }
        if (!mainProcess) {
            val own = ownErrors()
            if (own.isNotBlank()) { sb.appendLine(); sb.appendLine("Bu sürecin hata/uyarı günlükleri (uygulamanın kendi logları):"); sb.appendLine(own) }
        }
        val log = logcatTail()
        if (log.isNotBlank()) { sb.appendLine(); sb.appendLine("Son günlük satırları:"); sb.appendLine(log) }
        return sb.toString()
    }

    /** Nedenler zincirini (en dıştan en içe) ve en içteki istisnanın ilk kareleri: raporun en üstünde görünür. */
    fun rootCauseSummary(t: Throwable): String {
        val chain = ArrayList<Throwable>()
        var c: Throwable? = t
        while (c != null && chain.size < 10 && chain.none { it === c }) { chain.add(c); c = c.cause }
        val root = chain.last()
        val sb = StringBuilder()
        sb.appendLine("KÖK NEDEN: ${root.javaClass.name}: ${root.message?.take(300)}")
        root.stackTrace.take(10).forEach { sb.appendLine("   at $it") }
        if (chain.size > 1) {
            sb.appendLine("Neden zinciri:")
            chain.forEachIndexed { i, e -> sb.appendLine("  ${"→ ".repeat(i)}${e.javaClass.simpleName}: ${e.message?.take(160)}") }
        }
        sb.appendLine()
        return sb.toString()
    }

    /**
     * Ölen sürecin logcat'i: yığın kareleri ("\tat ...", "Suppressed") gürültüsünü ayıklar; ÖNCE benzersiz istisna/sinyal
     * başlıklarını (ilk oluşma sırasıyla), SONRA son E/W/F satırlarını verir. Kök neden satırı artık kesilmez.
     */
    private fun pidLog(pid: Int): String = try {
        val p = ProcessBuilder("logcat", "-d", "-b", "all", "-t", "4000").redirectErrorStream(true).start()
        val all = p.inputStream.bufferedReader().readLines()
        p.waitFor(3, TimeUnit.SECONDS); p.destroy()
        val mine = all.filter { Regex("""^\S+\s+\S+\s+$pid\s""").containsMatchIn(it) }
        val noise = Regex("""^\s*(at |\.\.\. \d+ more|Suppressed:)|\sat [\w.$<>]+\(""")
        val heads = LinkedHashMap<String, String>()
        val fatal = ArrayList<String>()
        mine.forEach { l ->
            val m0 = l.substringAfter(": ", l)
            if (m0.contains("FATAL EXCEPTION") || m0.contains("Abort message") || m0.contains("Fatal signal")) fatal.add(l.take(400))
            val msg = l.substringAfter(": ", l)
            if (!noise.containsMatchIn(msg) && Regex("Exception|Error|Caused by|FATAL|Fatal signal|Abort message|SIGABRT|failed|Failed|not initialized|couldn't|cannot|Unable|wasn't").containsMatchIn(msg)
                && (l.contains(" E ") || l.contains(" W ") || l.contains(" F "))) heads.putIfAbsent(msg.take(120), l.take(300))
        }
        val dbg = all.filter { it.contains(" DEBUG ") && Regex("Abort message|signal \\d|#0\\d pc").containsMatchIn(it) }.takeLast(24)
        val tail = mine.filter { (it.contains(" E ") || it.contains(" W ") || it.contains(" F ")) && !noise.containsMatchIn(it.substringAfter(": ", it)) }.takeLast(40)
        buildString {
            if (fatal.isNotEmpty()) { appendLine("ÖLÜMCÜL:"); fatal.takeLast(6).forEach { appendLine(it) } }
            // Son anlar: ölümden hemen önceki satırlar (her seviye, yığın kareleri hariç).
            val last = mine.filter { !noise.containsMatchIn(it.substringAfter(": ", it)) }.takeLast(25)
            if (heads.isNotEmpty()) { appendLine("İstisna/hata başlıkları (benzersiz):"); heads.values.take(30).forEach { appendLine(it) } }
            if (last.isNotEmpty()) { appendLine("\nÖlümden önceki son 25 satır:"); last.forEach { appendLine(it.take(260)) } }
            if (dbg.isNotEmpty()) { appendLine("\nSistem çökme dökümü (DEBUG):"); dbg.forEach { appendLine(it.take(260)) } }
            if (tail.isNotEmpty()) { appendLine("\nSon E/W/F satırları:"); tail.forEach { appendLine(it.take(260)) } }
        }.trimEnd().take(7000)
    } catch (_: Throwable) { "" }

    private fun ownErrors(): String = try {
        val p = ProcessBuilder("logcat", "-d", "-t", "1500", "--pid=${Process.myPid()}").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readLines()
        p.waitFor(2, TimeUnit.SECONDS); p.destroy()
        val stackLine = Regex("""^\s*(at |\.\.\. \d+ more|Suppressed:|Caused by:)""")
        out.filter { (it.contains(" E ") || it.contains(" W ")) && !stackLine.containsMatchIn(it.substringAfter(": ", it)) }
            .distinctBy { it.substringAfter(": ", it).take(100) }.takeLast(30).joinToString("\n") { it.take(240) }
    } catch (_: Throwable) { "" }

    /** Aynı UID'li süreçlerin logcat çıktısından, [keys] içeren son [n] satır. */
    fun logcatMatching(keys: List<String>, n: Int = 40): String = try {
        val p = ProcessBuilder("logcat", "-d", "-t", "3000").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readLines()
        p.waitFor(2, TimeUnit.SECONDS); p.destroy()
        out.filter { l -> keys.any { l.contains(it) } }.takeLast(n).joinToString("\n")
    } catch (_: Throwable) { "" }

    /** Ayni UID'li surecler birbirinin logcat satirlarini okuyabilir. */
    private fun logcatTail(): String = try {
        val p = ProcessBuilder("logcat", "-d", "-t", "600").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readLines()
        p.waitFor(2, TimeUnit.SECONDS); p.destroy()
        val keys = listOf("VClient", "ATHook", "AmsHook", "PmHook", "HookInstaller", "VService", "SvcHooks", "AndroidRuntime", "VSpace", "ActivityThread", "ActivityTaskManager")
        out.filter { l -> keys.any { l.contains(it) } && (l.contains(" E ") || l.contains(" W ") || l.contains(" I ")) && !l.substringAfter(": ", l).trimStart().startsWith("at ") }.takeLast(40).joinToString("\n")
    } catch (_: Throwable) { "" }

    @Volatile private var watchdogStarted = false
    @Volatile private var warnedBind = false

    /**
     * Ana is parcacigi bekcisi (:vN): ana thread 2,5 sn'den uzun yanit vermezse yiginini (ve digerlerinin ust karelerini)
     * kaydeder; 4 sn'yi gecerse (ANR esigi) "Klon Donma Tanilama Raporu" olarak popup'a dusurur. Surec basina en cok 2 rapor.
     */
    fun startMainThreadWatchdog() {
        if (watchdogStarted) return
        watchdogStarted = true
        val main = android.os.Looper.getMainLooper()
        val h = android.os.Handler(main)
        val t = Thread({
            var lastAck = System.currentTimeMillis()
            var pendingSince = 0L
            var reports = 0
            var reportedThisStall = false
            val ack = Runnable { lastAck = System.currentTimeMillis(); pendingSince = 0L; reportedThisStall = false }
            while (reports < 1) {
                try { Thread.sleep(500) } catch (_: InterruptedException) { return@Thread }
                val now = System.currentTimeMillis()
                if (pendingSince == 0L) { pendingSince = now; h.post(ack) }
                val stalled = now - pendingSince
                // Klon baglanirken (Application.onCreate ana is parcacigini mesgul eder, giris olayi yok) esik yuksektir: ANR degil, agir acilis.
                val limit = if (VClient.binding) 20_000L else 5_000L
                if (pendingSince != 0L && stalled >= limit && !reportedThisStall) {
                    reportedThisStall = true; reports++
                    try { recordStall(stalled, main.thread) } catch (_: Throwable) {}
                } else if (pendingSince != 0L && stalled >= 4_000L && !reportedThisStall && !warnedBind) {
                    warnedBind = true
                    warn("Klon açılışı ana iş parçacığını ${stalled} ms meşgul etti (Application.onCreate); donma sayılmadı")
                }
            }
        }, "clonex-main-watchdog")
        t.isDaemon = true
        t.start()
    }

    private fun recordStall(ms: Long, main: Thread) {
        val sb = StringBuilder()
        sb.appendLine("Klon: ${VClient.pkg} #${VClient.slot}")
        sb.appendLine("Ana iş parçacığı yaklaşık $ms ms yanıt vermedi (ANR eşiği 5000 ms).")
        sb.appendLine("\n--- ANA İŞ PARÇACIĞI (${main.state}) ---")
        main.stackTrace.take(40).forEach { sb.appendLine("   at $it") }
        sb.appendLine("\n--- Diğer iş parçacıkları (BLOCKED/WAITING öncelikli, ilk 8 kare) ---")
        val all = Thread.getAllStackTraces().entries.filter { it.key !== main && it.value.isNotEmpty() }.map { it.key to it.value }
            .sortedBy { if (it.first.state == Thread.State.BLOCKED) 0 else if (it.first.state == Thread.State.RUNNABLE) 1 else 2 }
        for ((th, st) in all.take(14)) {
            sb.appendLine("[${th.name}] ${th.state}")
            st.take(8).forEach { sb.appendLine("   at $it") }
        }
        store.write(build("Ana iş parçacığı $ms ms donuk", null, sb.toString().take(9000), title = TITLE_STALL))
    }

    @Volatile private var lastReported: Throwable? = null

    private class ReportingHandler(val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(th: Thread, e: Throwable) {
            // Zincirde birden fazla ReportingHandler olabilir (Meta isleyiciyi degistirince yeniden sarilir): ayni hatayi bir kez raporla.
            val first = synchronized(ReportingHandler::class.java) { if (lastReported === e) false else { lastReported = e; true } }
            if (!first) { prev?.uncaughtException(th, e); return }
            appendJavaBlock(th, e)
            try { recordCrashReport("Yakalanmayan Java hatası (iş parçacığı: ${th.name})", e, "Klon: ${VClient.pkg ?: "(bağlı değil)"} #${VClient.slot}") } catch (_: Throwable) {}
            prev?.uncaughtException(th, e)
        }
    }

    /** :vN surecinde yakalanmayan her istisnayi once rapora yaz, sonra varsayilan isleyiciye devret. */
    fun installUncaughtHandler() {
        Thread.setDefaultUncaughtExceptionHandler(ReportingHandler(Thread.getDefaultUncaughtExceptionHandler()))
    }

    /**
     * Instagram/Meta kendi varsayilan isleyicisini kurup bizimkini degistirir; sonra Java cokmesi rapora hic dusmez.
     * Isleyici bizimki degilse (zincirde yoksa) uzerine sararak ustte tutar. Bind sonrasi ilk 20 sn her 250 ms kontrol edilir.
     */
    fun keepUncaughtHandlerOnTop() {
        fun ensure() {
            var h = Thread.getDefaultUncaughtExceptionHandler()
            if (h is ReportingHandler) return
            Thread.setDefaultUncaughtExceptionHandler(ReportingHandler(h))
        }
        ensure()
        val t = Thread({
            val end = System.currentTimeMillis() + 20_000
            while (System.currentTimeMillis() < end) {
                try { Thread.sleep(250) } catch (_: InterruptedException) { return@Thread }
                try { ensure() } catch (_: Throwable) {}
            }
        }, "clonex-handler-keeper")
        t.isDaemon = true
        t.start()
    }
}
