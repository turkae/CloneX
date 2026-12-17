package com.clonex.engine.client

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.ProviderInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.IInterface
import android.os.Looper
import android.os.Process
import android.util.Log
import com.clonex.engine.VirtualCore
import com.clonex.engine.compat.DexGuard
import com.clonex.engine.compat.ModernAndroid
import com.clonex.engine.core.CloneSettings
import com.clonex.engine.diag.CrashReports
import com.clonex.engine.hook.ContentProviderHook
import com.clonex.engine.intent.IntentRewriter
import com.clonex.engine.nativeio.NativeEngine
import com.clonex.engine.nativeio.RuleBuilder
import com.clonex.engine.pm.ComponentKind
import com.clonex.engine.reflect.Refl
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Sanal (:vN) surecin istemci tarafi: surec bir klona baglanir (bindApplication benzeri):
 * native IO yonlendirme, klon LoadedApk'si, Application, ContentProvider'lar ve receiver'lar.
 */
object VClient {
    private const val TAG = "VClient"

    @Volatile var pkg: String? = null; private set
    @Volatile var slot: Int = 0; private set
    @Volatile var appInfo: ApplicationInfo? = null; private set
    @Volatile var loadedApk: Any? = null; private set
    @Volatile var application: Application? = null; private set
    @Volatile var settings: CloneSettings = CloneSettings(); private set
    @Volatile var spoofReport: String = ""; private set
    @Volatile var compatNotes: String = ""; private set

    val isBound: Boolean get() = application != null

    /** bindOnMain su an calisiyor (makeApplication + Application.onCreate dahil). */
    @Volatile var binding: Boolean = false; private set

    /**
     * Klon baglama BASLADI mi (pkg/appInfo atandi)? isBound'dan farki: Application.<init>/attachBaseContext sirasinda
     * da true'dur. Surec adi / paket kimligi sahteciligi tam o anlarda (Meta'nin "ana surec miyim?" denetimi) gerekir.
     */
    val isActive: Boolean get() = pkg != null && appInfo != null
    val classLoader: ClassLoader? get() = (loadedApk?.let { Refl.call(it, "getClassLoader") }) as? ClassLoader

    /** Bu surec verilen klona bagli mi (ya da bagli degilse baglanir)? Baska bir klona bagliysa false. */
    fun ensureBound(pkg: String, slot: Int, byUser: Boolean = false): Boolean {
        if (this.pkg == pkg && this.slot == slot && application != null) return true
        if (this.pkg != null) {
            CrashReports.record("Sanal süreç başka bir klona ayrılmış", null, "İstenen: $pkg #$slot, süreçte bağlı: ${this.pkg} #${this.slot}")
            return false
        }
        // Yalnızca kullanıcı eylemi (etkinlik açma) klonu başlatır; alarm/push/job/yayın/provider tetikleyicileri başlatamaz.
        if (byUser) VirtualCore.arm(pkg, slot)
        else if (!VirtualCore.isArmed(pkg, slot)) { refuseBackgroundStart(pkg, slot); return false }
        return onMain { bindOnMain(pkg, slot) } ?: run {
            CrashReports.record("Bağlama zaman aşımı (ana iş parçacığı yanıt vermedi)", null, "Klon: $pkg #$slot"); false
        }
    }

    @Volatile private var refusedWarned = false
    /** Arka plandan tetiklenen (kullanıcının açmadığı) klon süreci: bağlanmadan kapatılır, tablo girdisi bırakılır. */
    private fun refuseBackgroundStart(pkg: String, slot: Int) {
        if (!refusedWarned) { refusedWarned = true; CrashReports.warn("Arka plan başlatma engellendi: $pkg #$slot (klon yalnızca sen açınca çalışır)") }
        Handler(Looper.getMainLooper()).postDelayed({
            if (isActive) return@postDelayed
            try {
                VirtualCore.processes.owner(VirtualCore.stubIndex)?.let {
                    if (it.pkg == pkg && it.slot == slot && it.pid == 0) VirtualCore.processes.release(it.index)
                }
            } catch (_: Throwable) {}
            Process.killProcess(Process.myPid())
        }, 1500)
    }

    /**
     * Klonun tüm etkinlikleri kapandıysa (geri tuşu / Son Uygulamalar'dan kaldırma) 20 sn sonra süreç kapatılır ve klon
     * "açık" işaretinden çıkarılır: arka planda çalışmaz, kendiliğinden yeniden başlamaz.
     */
    fun onActivityDestroyed() {
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                val p = pkg ?: return@postDelayed
                val at = ActivityThreadRef.current()
                val map = Refl.get(at, ActivityThreadRef.clazz, "mActivities") as? Map<*, *> ?: return@postDelayed
                if (map.isNotEmpty() || binding) return@postDelayed
                VirtualCore.disarm(p, slot)
                VirtualCore.processes.releaseByPid(Process.myPid())
                Process.killProcess(Process.myPid())
            } catch (_: Throwable) {}
        }, 20_000)
    }

    /** ProcessTable'da bu surece ayrilmis klona bagla (StubProvider / StubJobService gibi giris noktalari icin). */
    fun ensureBoundFromTable(): Boolean {
        if (isBound) return true
        val e = VirtualCore.processes.owner(VirtualCore.stubIndex) ?: return false
        return ensureBound(e.pkg, e.slot)
    }

    private fun <T> onMain(block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        var result: T? = null
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { try { result = block() } finally { latch.countDown() } }
        return if (latch.await(30, TimeUnit.SECONDS)) result else null
    }

    @Synchronized
    private fun bindOnMain(pkg: String, slot: Int): Boolean {
        if (application != null) return this.pkg == pkg && this.slot == slot
        val vpm = VirtualCore.vpm
        if (!vpm.isInstalled(pkg, slot)) {
            // Kayit dosyasi (instances.tsv) bozulmus/eksik olabilir ama klonun dizini ve APK'si duruyorsa kaydi onar.
            val dirOk = java.io.File(VirtualCore.paths.spaceDir(slot), pkg).isDirectory
            val apkOk = VirtualCore.paths.baseApk(pkg).exists()
            if (dirOk && apkOk && VirtualCore.store.add(com.clonex.engine.core.CloneInstance(pkg, slot))) {
                CrashReports.warn("Klon kaydı onarıldı: $pkg #$slot (instances.tsv'de yoktu, dizin ve APK mevcuttu)")
            }
        }
        if (!vpm.isInstalled(pkg, slot)) {
            val f = VirtualCore.paths.instancesFile
            CrashReports.record("Klon kurulu değil", null, buildString {
                appendLine("$pkg #$slot")
                appendLine("Kayıtlı klonlar: ${VirtualCore.store.all().joinToString { "${it.pkg}#${it.slot}" }.ifEmpty { "(yok)" }}")
                appendLine("instances.tsv: ${if (f.exists()) "${f.length()} bayt, değişim ${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(f.lastModified()))}" else "YOK"}")
                appendLine("base.apk var mı: ${VirtualCore.paths.baseApk(pkg).exists()} · klon dizini var mı: ${java.io.File(VirtualCore.paths.spaceDir(slot), pkg).isDirectory}")
                appendLine("Süreç tablosu: ${VirtualCore.processes.snapshot().filterNotNull().joinToString { "v${it.index}=${it.pkg}#${it.slot}(pid ${it.pid})" }.ifEmpty { "(boş)" }}")
                append("Not: silinmiş bir klonun son görevinin (Son Uygulamalar) sistem tarafından yeniden başlatılması olabilir.")
            })
            return false
        }
        val vp = vpm.getPackage(pkg)
        if (vp == null) { CrashReports.record("APK ayrıştırılamadı (getPackageArchiveInfo null)", null, "Dosya: ${VirtualCore.paths.baseApk(pkg)}"); return false }
        val ai = vpm.applicationInfo(pkg, slot)
        if (ai == null) { CrashReports.record("ApplicationInfo üretilemedi", null, "$pkg #$slot"); return false }
        // Erken ata: bind sirasindaki sistem cagrilari (hostify) bu degerleri kullanir.
        // Klonun surec adi her zaman gercek paket adi (ana surec); stub sureci adi (com.clonex.app:vN) sizmasin.
        ai.processName = pkg
        this.pkg = pkg; this.slot = slot; this.appInfo = ai
        binding = true
        try {
            val paths = VirtualCore.paths
            paths.prepareGuestDirs(slot, pkg)
            // Android 14+: sinif yukleyiciden once tum kod dosyalari salt-okunur.
            DexGuard.protect(paths.baseApk(pkg))
            ai.splitSourceDirs?.forEach { DexGuard.protect(File(it)) }
            ai.nativeLibraryDir?.let { DexGuard.protectTree(File(it)) }

            NativeEngine.activate(RuleBuilder.build(paths, slot, pkg))
            // /proc/self/cmdline da klonun surec adini gostersin (Java tarafi: AppBindData.processName asagida).
            NativeEngine.setProcessName(pkg)
            // Native kodun yol'suz dlopen("libX.so") cagrilari icin klonun lib dizini (io_hooks.cpp yedek arama).
            ai.nativeLibraryDir?.let { try { android.system.Os.setenv("CLONEX_LIBDIR", it, true) } catch (_: Throwable) {} }
            // Process.myProcessName() ActivityThread'e degil Process.sArgV0'a bakar: stub adi (com.clonex.app:vN) sizmasin.
            if (!Refl.set(null, Process::class.java, "sArgV0", pkg)) compatNotes += "\nProcess.sArgV0 ayarlanamadı"

            settings = VirtualCore.settings(pkg, slot).let { s ->
                if (s.spoofAndroidId && s.androidId.isBlank()) {
                    s.copy(androidId = CloneSettings.randomAndroidId()).also { VirtualCore.updateSettings(pkg, slot, it) }
                } else s
            }
            spoofReport = Spoofer.applyBuild(settings)
            ContentProviderHook.flushSettingsProvider()
            val wrapped = ContentProviderHook.wrapExistingProviders() + ContentProviderHook.wrapSettingsHolders()
            if (wrapped > 0) compatNotes += "\n$wrapped önbellekli provider proxy ile sarıldı"

            val at = ActivityThreadRef.current()
            val atc = ActivityThreadRef.clazz
            // Surec adi: Application.getProcessName()/Process.myProcessName() ActivityThread.mBoundApplication.processName'den okunur.
            // Cok surecli uygulamalar (Meta/Instagram, Firebase, WebView) "ana surec miyim?" ve dex/AppComponentFactory
            // kararlarini buna gore verir; klon gercek paket adiyla calismis gibi gorunmeli. ClassLoader olusmadan ONCE ata.
            Refl.get(at, atc, "mBoundApplication")?.let { bound ->
                val bc = bound.javaClass
                if (!Refl.set(bound, bc, "processName", pkg)) compatNotes += "\nAppBindData.processName ayarlanamadı"
                Refl.set(bound, bc, "appInfo", ai)
            }
            val info = Refl.call(at, atc, "getPackageInfoNoCheck", ai, ActivityThreadRef.compatDefault)
                ?: throw IllegalStateException("LoadedApk olusturulamadi")
            loadedApk = info
            (Refl.get(info, info.javaClass, "mApplicationInfo") as? ApplicationInfo)?.processName = pkg
            registerLoadedApk(at, atc, pkg, info)
            val notes = ArrayList(LoadedApkCompat.align(info, ai))
            LoadedApkCompat.warmResources(info)?.let { notes.add(it) }
            notes.addAll(ensureSharedLibraries(info, ai))
            compatNotes = notes.joinToString("\n")
            CrashReports.appendStatus(listOf(
                "Klon: $pkg #$slot", "Uyumluluk notları: ${compatNotes.ifEmpty { "yok" }}", LoadedApkCompat.describe(info, ai),
            ))
            Refl.get(at, atc, "mBoundApplication")?.let { bound ->
                Refl.set(bound, bound.javaClass, "appInfo", ai)
                Refl.set(bound, bound.javaClass, "info", info)
            }
            // Bu surec artik bu klona ait: hata olsa bile ana uygulama sureci "bagli" gorur (zaman asimi raporu yanlis tetiklenmesin).
            VirtualCore.processes.registerPid(VirtualCore.stubIndex, pkg, slot, Process.myPid())
            if (ai.className.isNullOrEmpty()) compatNotes += "\nUYARI: ApplicationInfo.className boş (özel Application sınıfı bulunamadı)"
            CrashReports.keepUncaughtHandlerOnTop()   // Meta kendi isleyicisini kurunca bile Java cokmesi rapora dussun
            CrashReports.startMainThreadWatchdog()
            val app = Refl.call(info, info.javaClass, "makeApplication", false, null) as Application
            application = app
            ContextFixer.disableAutofill(app)
            com.clonex.engine.hook.GuestLocale.apply()
            com.clonex.engine.hook.SystemServiceHooks.patchAppWidget(app)
            CrashReports.appendStatus(listOf(
                "Application sınıfı: ${app.javaClass.name} (manifest: ${ai.className ?: "yok"})",
                "appComponentFactory: ${ai.appComponentFactory ?: "yok"} → LoadedApk'deki: ${Refl.get(info, info.javaClass, "mAppComponentFactory")?.javaClass?.name ?: "?"}",
                "Süreç adı (Java): ${Application.getProcessName()} · Process.myProcessName: ${Process.myProcessName()} · stub: ${VirtualCore.processName}",
                "mInitialApplication: ${Refl.get(at, atc, "mInitialApplication")?.javaClass?.name ?: "?"}",
            ))
            Refl.set(at, atc, "mInitialApplication", app)

            installProviders(at, app, vp.archiveInfo.providers, ai)
            registerReceivers(app, pkg, slot)

            verifyContextDirs(app, paths.guestData(slot, pkg))
            isolateWebView(slot, pkg)
            val instr = Refl.get(at, atc, "mInstrumentation") as android.app.Instrumentation
            instr.callApplicationOnCreate(app)
            Log.i(TAG, "bagli: $pkg slot=$slot surec=${VirtualCore.processName}")
            return true
        } catch (t: Throwable) {
            Log.e(TAG, "bind basarisiz: $pkg", t)
            CrashReports.record("Klon bağlama (bindApplication) başarısız", t,
                "Klon: $pkg #$slot\n${LoadedApkCompat.describe(loadedApk, ai)}\nUyumluluk notları: ${compatNotes.ifEmpty { "yok" }}")
            VirtualCore.processes.release(VirtualCore.stubIndex)
            application = null; loadedApk = null
            this.pkg = null; this.appInfo = null
            return false
        } finally {
            binding = false
        }
    }

    /**
     * getPackageInfoNoCheck LoadedApk'yi ActivityThread.mPackages'e KAYDETMEZ. Kaydedilmezse sistem etkinlik
     * baslatirken (performLaunchActivity -> getPackageInfo) ayni klon icin ikinci bir LoadedApk (ve ikinci
     * Application nesnesi) olusturur. Bind'daki ornegi kaydederek tek LoadedApk / tek Application saglanir.
     */
    /**
     * <uses-library> jar'lari (org.apache.http.legacy gibi) klon sinif yolunda degilse ekler. SDK surumlerine gore
     * LoadedApk sharedLibraryFiles'i yok sayabilir; BaseDexClassLoader.addDexPath ile garanti altina alinir.
     */
    private fun ensureSharedLibraries(info: Any, ai: ApplicationInfo): List<String> {
        val notes = ArrayList<String>()
        val files = ai.sharedLibraryFiles?.filter { it.endsWith(".jar") } ?: return notes
        val cl = try { Refl.call(info, "getClassLoader") as? dalvik.system.BaseDexClassLoader } catch (_: Throwable) { null } ?: return notes
        for (f in files) {
            if (cl.toString().contains(f)) continue
            try { Refl.call(cl, dalvik.system.BaseDexClassLoader::class.java, "addDexPath", f); notes.add("Ortak kütüphane sınıf yoluna eklendi: $f") }
            catch (t: Throwable) { notes.add("Ortak kütüphane eklenemedi ($f): ${t.javaClass.simpleName}") }
        }
        return notes
    }

    /** performLaunchActivity -> getPackageInfo aramasinin bind'daki LoadedApk'yi bulmasini her etkinlikte yeniden garantiler. */
    fun pinLoadedApk() {
        val info = loadedApk ?: return
        val p = pkg ?: return
        try {
            val at = ActivityThreadRef.current()
            val atc = ActivityThreadRef.clazz
            registerLoadedApk(at, atc, p, info)
            // ActivityThread.getPackageInfo: "mResources != null && !assets.isUpToDate()" ise LoadedApk'yi YENIDEN olusturur.
            // mResources'i bosaltmak aramanin her zaman bind'daki ornegi donmesini saglar (kaynaklar tembel yeniden kurulur).
            Refl.set(info, info.javaClass, "mResources", null)
            @Suppress("UNCHECKED_CAST")
            val rp = Refl.get(at, atc, "mResourcePackages") as? MutableMap<String, Any?>
            val lock = Refl.get(at, atc, "mResourcesManager") ?: rp
            if (rp != null && lock != null) synchronized(lock) { rp[p] = java.lang.ref.WeakReference(info) }
        } catch (_: Throwable) {}
    }

    private fun registerLoadedApk(at: Any, atc: Class<*>, pkg: String, info: Any) {
        try {
            @Suppress("UNCHECKED_CAST")
            val map = Refl.get(at, atc, "mPackages") as? MutableMap<String, Any?>
            if (map == null) { compatNotes += "\nActivityThread.mPackages bulunamadı (LoadedApk kaydedilemedi)"; return }
            val lock = Refl.get(at, atc, "mResourcesManager") ?: map
            synchronized(lock) { map[pkg] = java.lang.ref.WeakReference(info) }
        } catch (t: Throwable) { compatNotes += "\nLoadedApk kaydı başarısız: ${t.javaClass.simpleName}" }
    }

    /**
     * Application.onCreate'den once: filesDir/cacheDir/codeCacheDir sanal konteyner icinde ve yazilabilir olmali
     * (GPU shader onbellegi, WebView vb. buraya yazar). Disariya isaret ediyorsa ContextImpl alanlari duzeltilir.
     */
    private fun verifyContextDirs(app: Application, data: File) {
        val notes = ArrayList<String>()
        val base = app.baseContext
        val targets = listOf(
            Triple("getFilesDir", "mFilesDir", File(data, "files")),
            Triple("getCacheDir", "mCacheDir", File(data, "cache")),
            Triple("getCodeCacheDir", "mCodeCacheDir", File(data, "code_cache")),
        )
        for ((method, field, want) in targets) {
            want.mkdirs()
            var got = try { Refl.call(app, android.content.Context::class.java, method) as? File } catch (_: Throwable) { null }
            if (got == null || got.canonicalPath != want.canonicalPath) {
                if (Refl.set(base, base.javaClass, field, want)) {
                    notes.add("$method ${got?.path} → ${want.path} olarak düzeltildi")
                    got = try { Refl.call(app, android.content.Context::class.java, method) as? File } catch (_: Throwable) { null }
                } else notes.add("$method sanal konteyner dışında (${got?.path}) ve düzeltilemedi")
            }
            val ok = got != null && got.isDirectory && got.canWrite()
            if (!ok) { notes.add("$method yazılamıyor: ${got?.path}"); try { got?.mkdirs() } catch (_: Throwable) {} }
        }
        if (notes.isNotEmpty()) compatNotes = (compatNotes + "\n" + notes.joinToString("\n")).trim()
        CrashReports.appendStatus(listOf("Dizin doğrulama: ${notes.ifEmpty { listOf("tamam (files/cache/code_cache sanal konteynerde, yazılabilir)") }.joinToString("; ")}"))
    }

    /** Chromium/WebView veri dizini kilidi: her klon (slot+paket) kendi son ekini kullanir. */
    private fun isolateWebView(slot: Int, pkg: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        try {
            android.webkit.WebView.setDataDirectorySuffix("v${slot}_" + pkg.replace('.', '_'))
        } catch (t: Throwable) {
            compatNotes += "\nWebView veri dizini son eki ayarlanamadı: ${t.javaClass.simpleName}"
        }
    }

    private fun installProviders(at: Any, app: Application, raw: Array<ProviderInfo>?, ai: ApplicationInfo) {
        if (raw.isNullOrEmpty()) return
        // Sistem bir surece YALNIZCA o surecin provider'larini verir. Klon tek surecte (:vN) calistigi icin
        // android:process ile BASKA bir surece atanmis provider'lar (kendi dex/baglamlari orada yuklenir) atlanmali;
        // aksi halde ana surecte olmayan siniflar ClassNotFoundException verir.
        val mainProc = ai.processName?.takeIf { it.isNotEmpty() } ?: ai.packageName
        val skipped = ArrayList<String>()
        val seen = HashSet<String>()
        val published = try { Refl.get(at, ActivityThreadRef.clazz, "mLocalProvidersByName") as? Map<*, *> } catch (_: Throwable) { null }
        val list = raw.filter { p ->
            var ok = p.multiprocess || p.processName.isNullOrEmpty() || p.processName == mainProc
            if (!ok) skipped.add("${p.name} (${p.processName})")
            // Ayni sinif iki kez (veya zaten yayinlanmis) kurulmaz: "already published" uyarisi/cift ornek olusmasin.
            if (ok && (!seen.add(p.name) || published?.containsKey(android.content.ComponentName(p.packageName, p.name)) == true)) {
                ok = false
                CrashReports.warn("Zaten yayınlanmış provider atlandı: ${p.name}")
            }
            ok
        }.map { ProviderInfo(it).also { p -> p.applicationInfo = ai } }.sortedByDescending { it.initOrder }
        if (skipped.isNotEmpty()) {
            compatNotes += "\nBaşka sürece ait ${skipped.size} provider atlandı: ${skipped.take(6).joinToString()}"
            CrashReports.warn("Atlanan provider'lar (android:process): ${skipped.joinToString()}")
        }
        if (list.isEmpty()) return
        try { Refl.call(at, ActivityThreadRef.clazz, "installContentProviders", app, list) }
        catch (t: Throwable) { Log.e(TAG, "provider kurulumu", t) }
    }

    /** Klonun manifest receiver'larini calisma zamaninda kaydeder (surec calistigi surece implicit yayinlari alir). */
    private fun registerReceivers(app: Application, pkg: String, slot: Int) {
        val vp = VirtualCore.vpm.getPackage(pkg) ?: return
        for (pc in vp.components[ComponentKind.RECEIVER].orEmpty()) {
            for (f in pc.filters) {
                try {
                    ModernAndroid.registerReceiver(VirtualCore.context, GuestReceiverBridge(pc.name), IntentFilter(f), true)
                } catch (t: Throwable) { Log.w(TAG, "receiver kaydi ${pc.name}", t) }
            }
        }
    }

    /** Calisma zamani kayitli kopru: gercek klon receiver'ini olusturup onReceive cagirir. */
    private class GuestReceiverBridge(private val className: String) : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { dispatchReceiver(className, intent, this) }
    }

    /** StubReceiver / GuestReceiverBridge icinden: klon receiver'ini yaratip onReceive'i calistirir. */
    fun dispatchReceiver(className: String, intent: Intent, stub: BroadcastReceiver) {
        val cl = classLoader ?: return
        val app = application ?: return
        try {
            // Sistem gibi AppComponentFactory ile olustur: Meta'nin fabrikasi ikincil dex'teki siniflari da yukleyebilir.
            val factory = try { loadedApk?.let { Refl.call(it, "getAppComponentFactory") } as? android.app.AppComponentFactory } catch (_: Throwable) { null }
            val r = (try { factory?.instantiateReceiver(cl, className, intent) } catch (_: ClassNotFoundException) { null })
                ?: cl.loadClass(className).getDeclaredConstructor().newInstance() as BroadcastReceiver
            val pending = try { Refl.call(stub, BroadcastReceiver::class.java, "getPendingResult") } catch (_: Throwable) { null }
            if (pending != null) Refl.call(r, BroadcastReceiver::class.java, "setPendingResult", pending)
            intent.setExtrasClassLoader(cl)
            r.onReceive(app, intent)
            // Klon goAsync() cagirdiysa sonucu stub'dan ayir; sistem erken bitirmesin.
            if (pending != null && Refl.call(r, BroadcastReceiver::class.java, "getPendingResult") == null) stub.goAsync()
        } catch (e: ClassNotFoundException) {
            // Bu kurulumda sinifi olmayan (devre disi / sonradan indirilen dex) receiver: olagan, kullaniciya raporlanmaz.
            CrashReports.warn("Receiver sınıfı bulunamadı, atlandı: $className")
        } catch (t: Throwable) {
            Log.e(TAG, "receiver $className", t)
        }
    }

    /** Klonun ContentProvider'inin IContentProvider baglayicisi (StubProvider.call koprusu icin). */
    fun providerBinder(authority: String): IBinder? {
        val app = application ?: return null
        return try {
            val at = ActivityThreadRef.current()
            val prov = Refl.call(at, ActivityThreadRef.clazz, "acquireExistingProvider", app, authority, Process.myUid() / 100000, true)
            (prov as? IInterface)?.asBinder()
        } catch (t: Throwable) { Log.e(TAG, "providerBinder", t); null }
    }
}
