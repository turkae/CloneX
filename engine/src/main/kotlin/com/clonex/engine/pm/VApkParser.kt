package com.clonex.engine.pm

import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.os.Build
import android.os.PatternMatcher
import com.clonex.engine.reflect.Refl
import org.xmlpull.v1.XmlPullParser
import java.io.File

/**
 * Paket ayristirici: PackageManager.getPackageArchiveInfo ile bilesen/izin/imza bilgisi,
 * AndroidManifest.xml ikili XML'inden de intent-filter'lar (PackageInfo bunlari vermez) okunur.
 */
object VApkParser {
    private const val NS = "http://schemas.android.com/apk/res/android"

    @Suppress("DEPRECATION")
    private fun archiveFlags(): Int {
        var f = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS or
            PackageManager.GET_RECEIVERS or PackageManager.GET_META_DATA or PackageManager.GET_PERMISSIONS or
            PackageManager.GET_CONFIGURATIONS or PackageManager.GET_SHARED_LIBRARY_FILES
        f = f or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
        return f
    }

    @Suppress("DEPRECATION")
    fun parse(ctx: Context, apk: File): VPackage? {
        val dir = apk.parentFile
        val splits = dir?.listFiles { f -> SPLIT_NUM.matches(f.name) }
            ?.sortedBy { it.name.removePrefix("split_").removeSuffix(".apk").toIntOrNull() ?: 0 }.orEmpty()
        // Split'li uygulamada once dizini (cluster) ayristir: splitNames/splitSourceDirs/splitFlags dogru dolar.
        var info = if (splits.isNotEmpty() && dir != null) try { ctx.packageManager.getPackageArchiveInfo(dir.path, archiveFlags()) } catch (_: Throwable) { null } else null
        if (info == null) info = ctx.packageManager.getPackageArchiveInfo(apk.path, archiveFlags()) ?: return null
        val ai = info.applicationInfo ?: return null
        ai.sourceDir = apk.path
        ai.publicSourceDir = apk.path
        val pkg = info.packageName
        val comps = LinkedHashMap<ComponentKind, ArrayList<ParsedComponent>>().also { m -> ComponentKind.values().forEach { m[it] = ArrayList() } }
        val names = ArrayList<String?>()
        val libs = LinkedHashSet<String>()
        for ((i, f) in (listOf(apk) + splits).withIndex()) {
            val (splitName, c) = parseManifest(f, pkg, libs)
            if (i > 0) names.add(splitName)
            c.forEach { (k, v) -> comps.getValue(k).addAll(v) }
        }
        linkNamedSplits(dir, names)
        return VPackage(pkg, info, ai, comps, findLauncher(comps), names, libs.toList())
    }

    private val SPLIT_NUM = Regex("split_\\d+\\.apk")

    /**
     * Gerçek Android'de split dosyası `split_<ad>.apk` (ör. split_i18n_tr_TR.apk) adıyla durur; Instagram/Meta gibi uygulamalar
     * "kurulu split dosyası beklenen yerde mi?" diye bu adla bakar. Numaralı dosyalara (split_N.apk) göreli sembolik bağ açılır.
     */
    private fun linkNamedSplits(dir: File?, names: List<String?>) {
        if (dir == null) return
        names.forEachIndexed { i, n ->
            if (n.isNullOrEmpty()) return@forEachIndexed
            try {
                val link = File(dir, "split_$n.apk")
                if (!link.exists()) android.system.Os.symlink("split_${i + 1}.apk", link.path)
            } catch (_: Throwable) {}
        }
    }

    private fun findLauncher(c: Map<ComponentKind, List<ParsedComponent>>): String? {
        val acts = c[ComponentKind.ACTIVITY].orEmpty()
        fun has(cat: String) = acts.firstOrNull { a ->
            a.filters.any { it.hasAction(android.content.Intent.ACTION_MAIN) && it.hasCategory(cat) }
        }
        return (has(android.content.Intent.CATEGORY_LAUNCHER) ?: has(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
            ?: acts.firstOrNull { a -> a.filters.any { it.hasAction(android.content.Intent.ACTION_MAIN) } })?.name
    }

    private fun qualify(pkg: String, n: String): String = when {
        n.startsWith(".") -> pkg + n
        !n.contains('.') -> "$pkg.$n"
        else -> n
    }

    /** AndroidManifest.xml'i AssetManager uzerinden okuyup bilesen + intent-filter listesi cikarir. */
    private fun parseManifest(apk: File, pkg: String, libs: MutableSet<String>? = null): Pair<String?, Map<ComponentKind, List<ParsedComponent>>> {
        val out = ComponentKind.values().associateWith { ArrayList<ParsedComponent>() }
        var splitName: String? = null
        var am: AssetManager? = null
        try {
            am = Refl.newInstance(AssetManager::class.java) as AssetManager
            val cookie = Refl.call(am, AssetManager::class.java, "addAssetPath", apk.path) as Int
            if (cookie == 0) return splitName to out
            am.openXmlResourceParser(cookie, "AndroidManifest.xml").use { p ->
                var kind: ComponentKind? = null
                var name: String? = null
                var target: String? = null
                var filters = ArrayList<IntentFilter>()
                var cur: IntentFilter? = null
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG) {
                        when (p.name) {
                            "manifest" -> splitName = p.getAttributeValue(null, "split")
                            "uses-library" -> p.getAttributeValue(NS, "name")?.let { libs?.add(it) }
                            "activity", "activity-alias", "service", "receiver", "provider" -> {
                                kind = when (p.name) {
                                    "service" -> ComponentKind.SERVICE
                                    "receiver" -> ComponentKind.RECEIVER
                                    "provider" -> ComponentKind.PROVIDER
                                    else -> ComponentKind.ACTIVITY
                                }
                                name = p.getAttributeValue(NS, "name")?.let { qualify(pkg, it) }
                                target = p.getAttributeValue(NS, "targetActivity")?.let { qualify(pkg, it) }
                                filters = ArrayList()
                            }
                            "intent-filter" -> if (kind != null) {
                                cur = IntentFilter()
                                p.getAttributeValue(NS, "priority")?.toIntOrNull()?.let { cur.priority = it }
                            }
                            "action" -> cur?.let { f -> p.getAttributeValue(NS, "name")?.let(f::addAction) }
                            "category" -> cur?.let { f -> p.getAttributeValue(NS, "name")?.let(f::addCategory) }
                            "data" -> cur?.let { addData(it, p) }
                        }
                    } else if (ev == XmlPullParser.END_TAG) {
                        when (p.name) {
                            "intent-filter" -> { cur?.let { filters.add(it) }; cur = null }
                            "activity", "activity-alias", "service", "receiver", "provider" -> {
                                val k = kind
                                val n = name
                                if (k != null && n != null) out.getValue(k).add(ParsedComponent(n, k, filters, target))
                                kind = null; name = null; target = null
                            }
                        }
                    }
                    ev = p.next()
                }
            }
        } catch (_: Throwable) {
            // Gizli API erisilemezse intent-filter'siz devam edilir (acik niyetler yine calisir).
        } finally {
            try { am?.close() } catch (_: Throwable) {}
        }
        return splitName to out
    }

    private fun addData(f: IntentFilter, p: android.content.res.XmlResourceParser) {
        fun a(n: String): String? = p.getAttributeValue(NS, n)
        a("scheme")?.let(f::addDataScheme)
        val host = a("host")
        if (host != null) f.addDataAuthority(host, a("port"))
        a("path")?.let { f.addDataPath(it, PatternMatcher.PATTERN_LITERAL) }
        a("pathPrefix")?.let { f.addDataPath(it, PatternMatcher.PATTERN_PREFIX) }
        a("pathPattern")?.let { f.addDataPath(it, PatternMatcher.PATTERN_SIMPLE_GLOB) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) a("pathAdvancedPattern")?.let { f.addDataPath(it, PatternMatcher.PATTERN_ADVANCED_GLOB) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) a("pathSuffix")?.let { f.addDataPath(it, PatternMatcher.PATTERN_SUFFIX) }
        a("mimeType")?.let { try { f.addDataType(it) } catch (_: IntentFilter.MalformedMimeTypeException) {} }
    }
}
