package com.clonex.engine.client

import android.content.pm.ApplicationInfo
import com.clonex.engine.reflect.Refl

/**
 * Sanal LoadedApk alanlarini (mApplicationInfo, mAppDir, mResDir, mSplitAppDirs, mSplitResDirs, mLibDir, mDataDir)
 * SDK surumleri arasinda alan adi/tip farklarina dayanikli sekilde klonun ApplicationInfo'suyla hizalar.
 * Hicbir alan eksikligi sureci dusurmez; sonuc, tanilama raporuna yazilacak notlar olarak doner.
 */
object LoadedApkCompat {
    private val loadedApkClass: Class<*>? by lazy { Refl.clazz("android.app.LoadedApk") }

    /** ContextImpl'in LoadedApk'si: ad (mPackageInfo) bulunamazsa TIPE gore (surumler arasi alan adi degisebilir). */
    fun packageInfoField(impl: Any): java.lang.reflect.Field? {
        val c = impl.javaClass
        Refl.field(c, "mPackageInfo")?.let { return it }
        return loadedApkClass?.let { Refl.fieldByType(c, it) }
    }

    fun packageInfoOf(impl: Any): Any? = try { packageInfoField(impl)?.get(impl) } catch (_: Throwable) { null }

    /** ActivityClientRecord.packageInfo (ad veya tip ile). */
    fun recordPackageField(r: Any): java.lang.reflect.Field? {
        Refl.field(r.javaClass, "packageInfo")?.let { return it }
        return loadedApkClass?.let { Refl.fieldByType(r.javaClass, it) }
    }

    fun align(info: Any, ai: ApplicationInfo): List<String> {
        val notes = ArrayList<String>()
        val c = info.javaClass
        fun str(name: String, value: String?) {
            val f = Refl.field(c, name)
            if (f == null) { notes.add("LoadedApk.$name alanı yok (atlandı)"); return }
            try {
                if (f.type == String::class.java && f.get(info) != value) f.set(info, value)
            } catch (t: Throwable) { notes.add("LoadedApk.$name yazılamadı: ${t.javaClass.simpleName}") }
        }
        fun arr(name: String, value: Array<String>?) {
            val f = Refl.field(c, name)
            if (f == null) { if (value != null) notes.add("LoadedApk.$name alanı yok (atlandı)"); return }
            try {
                if (f.type == Array<String>::class.java && !java.util.Arrays.equals(f.get(info) as? Array<String>, value)) f.set(info, value)
            } catch (t: Throwable) { notes.add("LoadedApk.$name yazılamadı: ${t.javaClass.simpleName}") }
        }
        try {
            val f = Refl.field(c, "mApplicationInfo") ?: Refl.fieldByType(c, ApplicationInfo::class.java)
            if (f != null && f.get(info) !== ai) f.set(info, ai)
            else if (f == null) notes.add("LoadedApk.mApplicationInfo alanı yok (atlandı)")
        } catch (t: Throwable) { notes.add("LoadedApk.mApplicationInfo yazılamadı: ${t.javaClass.simpleName}") }
        str("mAppDir", ai.sourceDir)
        str("mResDir", ai.sourceDir)
        str("mLibDir", ai.nativeLibraryDir)
        str("mDataDir", ai.dataDir)
        arr("mSplitAppDirs", ai.splitSourceDirs)
        arr("mSplitResDirs", ai.splitSourceDirs)
        return notes
    }

    /** Kaynaklari erkenden yukler: Resources$NotFoundException / split sorunlari bind'dan once gorunur olsun. */
    fun warmResources(info: Any): String? = try {
        Refl.call(info, "getResources"); null
    } catch (t: Throwable) { "Kaynaklar yüklenemedi: ${t.javaClass.simpleName}: ${t.message}" }

    /** APK'lardaki dex/jar benzeri kod girdilerini listeler (uygulama ikinci dex'ini kendi yukluyorsa burada gorunur). */
    fun codeInventory(ai: ApplicationInfo?): String {
        if (ai == null) return "(ApplicationInfo yok)"
        val files = listOfNotNull(ai.sourceDir) + (ai.splitSourceDirs?.toList() ?: emptyList())
        val rx = Regex("(?i)(^classes\\d*\\.dex$)|(\\.dex$)|(\\.dex\\.jar$)|(\\.odex$)|(\\.vdex$)|(secondary)|(\\.jar$)|(\\.dex\\.xz$)|(\\.dex\\.zst$)")
        val sb = StringBuilder()
        for (f in files) try {
            java.util.zip.ZipFile(f).use { z ->
                val hits = z.entries().asSequence().map { it.name }.filter { rx.containsMatchIn(it) }.take(25).toList()
                if (hits.isNotEmpty()) sb.appendLine("${java.io.File(f).name}: ${hits.joinToString()}")
            }
        } catch (t: Throwable) { sb.appendLine("${java.io.File(f).name}: okunamadı (${t.javaClass.simpleName})") }
        return sb.toString().trimEnd().ifEmpty { "(kod girdisi bulunamadı)" }
    }

    /** Sinif yukleyici (dex yollari + native kutuphane dizinleri) ve split dizinleri ozeti. */
    fun describe(info: Any?, ai: ApplicationInfo?): String {
        val sb = StringBuilder()
        if (ai != null) {
            sb.appendLine("sourceDir: ${ai.sourceDir}")
            sb.appendLine("splitSourceDirs: ${ai.splitSourceDirs?.joinToString { java.io.File(it).name } ?: "yok"}")
            sb.appendLine("splitNames: ${try { (Refl.get(ai, "splitNames") as? Array<*>)?.joinToString() ?: "yok" } catch (_: Throwable) { "?" }}")
            sb.appendLine("nativeLibraryDir: ${ai.nativeLibraryDir} (${java.io.File(ai.nativeLibraryDir ?: "-").list()?.size ?: 0} dosya)")
        }
        if (info != null) try {
            sb.appendLine("sınıf yükleyici: ${(Refl.call(info, "getClassLoader") as? ClassLoader).toString().take(900)}")
        } catch (t: Throwable) { sb.appendLine("sınıf yükleyici alınamadı: ${t.javaClass.simpleName}: ${t.message}") }
        return sb.toString().trimEnd()
    }
}
