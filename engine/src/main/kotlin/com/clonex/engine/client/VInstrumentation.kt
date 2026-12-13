package com.clonex.engine.client

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PersistableBundle
import com.clonex.engine.intent.IntentRewriter
import com.clonex.engine.reflect.Refl
import java.lang.reflect.Modifier

/**
 * ActivityThread.mInstrumentation yerine gecer:
 *  - newApplication: klon Application'i olusmadan once ContextImpl paket adlarini ana pakete esler.
 *  - callActivityOnCreate: etkinlik baglamini duzeltir.
 *  - callActivityOnNewIntent: stub intent'i gercek klon intent'ine cevirir.
 */
class VInstrumentation(private val base: Instrumentation) : Instrumentation() {
    init {
        // Orijinal Instrumentation durumunu (mThread, mMessageQueue, ...) kopyala.
        for (f in Instrumentation::class.java.declaredFields) {
            if (Modifier.isStatic(f.modifiers)) continue
            try { f.isAccessible = true; f.set(this, f.get(base)) } catch (_: Throwable) {}
        }
    }

    override fun newApplication(cl: ClassLoader?, className: String?, context: Context?): Application {
        // Klon zaten baglandiysa (Application var) sistemin etkinlik baslatirken olusturdugu ikinci LoadedApk icin
        // ikinci bir Application olusturma: mevcut tek Application'i dondur.
        VClient.application?.let { return it }
        ContextFixer.fix(context)
        return base.newApplication(cl, className, context)
    }

    private val appCreated = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Application, Boolean>())

    /** Application.onCreate bir Application icin yalnizca BIR kez calisir. */
    override fun callApplicationOnCreate(app: Application?) {
        if (app == null) return base.callApplicationOnCreate(app)
        synchronized(appCreated) { if (!appCreated.add(app)) return }
        base.callApplicationOnCreate(app)
    }

    @Throws(InstantiationException::class, IllegalAccessException::class, ClassNotFoundException::class)
    override fun newActivity(cl: ClassLoader?, className: String?, intent: Intent?): Activity {
        // ContextImpl olustu; attach'ten once klon adini geri yukle.
        ContextWindow.end()
        return base.newActivity(cl, className, intent)
    }

    /** Etkinligin ContextImpl'i bind'daki LoadedApk'den farkliysa (sistem ikinci bir LoadedApk uretmisse) bind'dakini kullan. */
    private fun adoptLoadedApk(activity: Activity) {
        val mine = VClient.loadedApk ?: return
        val impl = ContextFixer.implOf(activity) ?: return
        val f = LoadedApkCompat.packageInfoField(impl)
        if (f == null) { com.clonex.engine.diag.CrashReports.warn("ContextImpl LoadedApk alanı bulunamadı (ad ve tip ile arandı)"); }
        else try {
            val cur = f.get(impl)
            if (cur !== mine) {
                f.set(impl, mine)
                com.clonex.engine.diag.CrashReports.warn("Etkinlik farklı LoadedApk ile oluşmuştu (${System.identityHashCode(cur)}); bind'daki (${System.identityHashCode(mine)}) ile değiştirildi")
            }
        } catch (t: Throwable) { com.clonex.engine.diag.CrashReports.warn("mPackageInfo değiştirilemedi: ${t.javaClass.simpleName}") }
        syncRecordPackageInfo(activity, mine)
    }

    /** ActivityClientRecord.packageInfo (r.packageInfo) de bind'daki LoadedApk olsun. Kayit, performLaunchActivity icinde olusur. */
    private fun syncRecordPackageInfo(activity: Activity, mine: Any) {
        try {
            val at = ActivityThreadRef.current()
            val token = Refl.get(activity, Activity::class.java, "mToken") ?: return
            val map = Refl.get(at, ActivityThreadRef.clazz, "mActivities") as? Map<*, *> ?: return
            val r = map[token] ?: return
            val rf = LoadedApkCompat.recordPackageField(r) ?: return
            if (rf.get(r) !== mine) rf.set(r, mine)
        } catch (_: Throwable) {}
    }

    @Volatile private var langReported = false
    /** Instagram "dil paketi bekleme" ekranı açıldıysa tanı raporu (dil durumu + ilgili günlükler). */
    private fun diagLanguageScreen(activity: Activity) {
        if (langReported || !activity.javaClass.name.contains("WaitingForStrings")) return
        langReported = true
        Thread {
            try {
                Thread.sleep(4000)
                val cfg = activity.resources.configuration
                val extra = buildString {
                    appendLine("Dil bekleme ekranı: ${activity.javaClass.name}")
                    appendLine("Etkinlik yapılandırma dili: ${cfg.locales.toLanguageTags()} · Locale.getDefault: ${java.util.Locale.getDefault().toLanguageTag()}")
                    appendLine("Kayıtlı klon dili: ${com.clonex.engine.hook.GuestLocale.load()?.toLanguageTags() ?: "yok"}")
                    appendLine("Splitler: ${activity.applicationInfo.splitSourceDirs?.joinToString { it.substringAfterLast('/') }}")
                    appendLine(com.clonex.engine.diag.CrashReports.logcatMatching(listOf("FrscLanguage", "WaitingForStrings", "i18n", "Locale", "locale", "Language"), 40))
                }
                com.clonex.engine.diag.CrashReports.record("Instagram dil paketi bekleme ekranı açıldı", null, extra)
            } catch (_: Throwable) {}
        }.start()
    }

    override fun callActivityOnCreate(activity: Activity, icicle: Bundle?) {
        diagLanguageScreen(activity)
        adoptLoadedApk(activity)
        ContextFixer.fix(activity)
        ContextFixer.disableAutofill(activity); com.clonex.engine.hook.GuestLocale.apply()
        base.callActivityOnCreate(activity, icicle)
        anyActivityCreated = true
    }

    override fun callActivityOnCreate(activity: Activity, icicle: Bundle?, persistentState: PersistableBundle?) {
        adoptLoadedApk(activity)
        ContextFixer.fix(activity)
        ContextFixer.disableAutofill(activity); com.clonex.engine.hook.GuestLocale.apply()
        base.callActivityOnCreate(activity, icicle, persistentState)
        anyActivityCreated = true
    }

    /**
     * Etkinlik oluşturma/yaşam döngüsü hatası: süreci çökertmek (sistem "CloneX sürekli duruyor" diyaloğu) yerine
     * tam neden zinciriyle raporla ve etkinliği sessizce sonlandır. true = hata ele alındı.
     */
    override fun onException(obj: Any?, e: Throwable?): Boolean {
        ContextWindow.end()
        if (e == null) return base.onException(obj, e)
        val launchFailure = e.stackTrace.any { it.methodName == "performLaunchActivity" } &&
            e.stackTrace.none { it.methodName == "installProvider" || it.methodName == "installContentProviders" }
        if (launchFailure) {
            // Etkinlik OLUSTURMA hatasi yutulursa sistem yasam dongusunu surdurur ve handleStartActivity
            // "Can't start activity that is not stopped" ISE'si firlatir (asil hata gizlenir). Bu yuzden once
            // tam raporla; ilk etkinlik hic acilamadiysa sureci sessizce sonlandir, aksi halde hatayi ilet.
            reportActivityFailure(obj, e)
            if (!anyActivityCreated) {
                try { android.os.Process.killProcess(android.os.Process.myPid()) } catch (_: Throwable) {}
            }
            return false
        }
        // Provider kurulumu hatasi ölümcül degil: tek bir provider yuzunden pencere/cokme olmasin; uyari olarak kaydet.
        if (e.stackTrace.any { it.methodName == "installProvider" || it.methodName == "installContentProviders" }) {
            com.clonex.engine.diag.CrashReports.warn("Provider kurulamadı: ${e.javaClass.simpleName}: ${e.message?.take(200)}")
            return true
        }
        reportActivityFailure(obj, e)
        return true
    }

    private fun recordPackageSame(act: Activity): String = try {
        val at = ActivityThreadRef.current()
        val token = Refl.get(act, Activity::class.java, "mToken")
        val r = (Refl.get(at, ActivityThreadRef.clazz, "mActivities") as? Map<*, *>)?.get(token)
        val f = r?.let { LoadedApkCompat.recordPackageField(it) }
        if (r == null || f == null) "kayıt bulunamadı" else (f.get(r) === VClient.loadedApk).toString()
    } catch (t: Throwable) { "okunamadı (${t.javaClass.simpleName})" }

    @Volatile private var anyActivityCreated = false

    private fun reportActivityFailure(obj: Any?, e: Throwable) {
        try {
            val cl = VClient.classLoader
            val act = obj as? Activity
            val info = StringBuilder()
            info.appendLine("Klon: ${VClient.pkg} #${VClient.slot}")
            info.appendLine("Etkinlik: ${obj?.javaClass?.name ?: "(oluşturulamadı)"}")
            if (act != null) {
                info.appendLine("Etkinlik sınıf yükleyicisi klonunki mi: ${act.javaClass.classLoader === cl}")
                val pi = ContextFixer.implOf(act)?.let { LoadedApkCompat.packageInfoOf(it) }
                info.appendLine("Etkinliğin LoadedApk'si bind'dakiyle aynı mı: ${pi === VClient.loadedApk}")
                info.appendLine("LoadedApk kimlikleri: etkinlik=${pi?.let { System.identityHashCode(it) } ?: "okunamadı"} bind=${System.identityHashCode(VClient.loadedApk)}")
                info.appendLine("ActivityClientRecord.packageInfo bind'dakiyle aynı mı: ${recordPackageSame(act)}")
                info.appendLine("Etkinlik getApplication(): ${act.application?.javaClass?.name} · bind Application: ${VClient.application?.javaClass?.name} · aynı örnek: ${act.application === VClient.application}")
                info.appendLine("Tema kaynağı: 0x${Integer.toHexString(act.applicationInfo?.theme ?: 0)} · intent: ${act.intent}")
            }
            info.appendLine("Klon sınıf yükleyicisi: ${cl.toString().take(500)}")
            info.appendLine("APK kod girdileri:\n${LoadedApkCompat.codeInventory(VClient.appInfo)}")
            info.appendLine("Süreç adı (ActivityThread): ${android.app.Application.getProcessName()}")
            info.appendLine("Ek bilgi: ${VClient.compatNotes.ifEmpty { "yok" }}")
            com.clonex.engine.diag.CrashReports.recordCrashReport("Etkinlik başlatılamadı / yaşam döngüsü hatası", e, info.toString())
        } catch (_: Throwable) {}
    }

    override fun callActivityOnNewIntent(activity: Activity, intent: Intent?) {
        val real = IntentRewriter.unwrap(intent, VClient.classLoader)?.target?.also { it.setExtrasClassLoader(VClient.classLoader) }
        base.callActivityOnNewIntent(activity, real ?: intent)
    }

    companion object {
        fun install() {
            val at = ActivityThreadRef.current()
            val orig = Refl.get(at, ActivityThreadRef.clazz, "mInstrumentation") as? Instrumentation ?: return
            if (orig is VInstrumentation) return
            Refl.set(at, ActivityThreadRef.clazz, "mInstrumentation", VInstrumentation(orig))
        }
    }
}
