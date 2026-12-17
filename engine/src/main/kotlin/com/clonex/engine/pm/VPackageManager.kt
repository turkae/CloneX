package com.clonex.engine.pm

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Parcel
import android.os.Process
import com.clonex.engine.core.InstanceStore
import com.clonex.engine.core.VirtualPaths
import com.clonex.engine.reflect.Refl
import java.util.concurrent.ConcurrentHashMap

/**
 * Sanal paket kayit defteri (VPackageManager): klonlanan uygulamalarin PackageInfo / ApplicationInfo /
 * ActivityInfo / ServiceInfo / ProviderInfo / imza sorgularini kendi verisinden yanitlar.
 * Her surecte bagimsiz bir kopya vardir; kalici veri dosyalardadir.
 */
class VPackageManager(
    private val ctx: Context,
    val paths: VirtualPaths,
    val store: InstanceStore,
) {
    private val parsed = ConcurrentHashMap<String, VPackage>()
    private val metas = ConcurrentHashMap<String, VAppMeta>()

    fun meta(pkg: String): VAppMeta? =
        metas[pkg] ?: VAppInstaller.readMeta(paths, pkg)?.also { metas[pkg] = it }

    private val appInfos = ConcurrentHashMap<String, ApplicationInfo>()

    private val pkgInfos = ConcurrentHashMap<String, PackageInfo>()

    fun invalidate(pkg: String) { parsed.remove(pkg); metas.remove(pkg); appInfos.keys.removeAll { it.startsWith("$pkg#") }; pkgInfos.keys.removeAll { it.startsWith("$pkg#") } }

    fun getPackage(pkg: String): VPackage? {
        parsed[pkg]?.let { return it }
        val apk = paths.baseApk(pkg)
        if (!apk.exists()) return null
        val p = VApkParser.parse(ctx, apk) ?: return null
        parsed[pkg] = p
        return p
    }

    fun isInstalled(pkg: String, slot: Int) = store.contains(pkg, slot) && paths.baseApk(pkg).exists()

    fun packagesInSlot(slot: Int): List<String> = store.all().filter { it.slot == slot }.map { it.pkg }.distinct()

    // ---- ApplicationInfo ----
    /** Sablon bir kez uretilir (dosya okuma/ayristirma/kutuphane arama pahali); her cagriya kopya verilir. */
    fun applicationInfo(pkg: String, slot: Int): ApplicationInfo? {
        appInfos["$pkg#$slot"]?.let { return ApplicationInfo(it) }
        val built = buildApplicationInfo(pkg, slot) ?: return null
        appInfos["$pkg#$slot"] = built
        return ApplicationInfo(built)
    }

    private fun buildApplicationInfo(pkg: String, slot: Int): ApplicationInfo? {
        val vp = getPackage(pkg) ?: return null
        val meta = meta(pkg)
        val ai = ApplicationInfo(vp.baseAppInfo)
        val apk = paths.baseApk(pkg)
        ai.sourceDir = apk.path
        ai.publicSourceDir = apk.path
        val splits = (1..(meta?.splitCount ?: 0)).map { java.io.File(paths.appDir(pkg), "split_$it.apk") }.filter { it.exists() }
        if (splits.isNotEmpty()) {
            // Cluster ayristirmasi bunlari zaten doldurmus olabilir; eksik/yanlis ise dosyalardan yeniden kur.
            val cur = ai.splitSourceDirs
            val valid = cur != null && cur.size == splits.size && cur.all { java.io.File(it).exists() && it.startsWith(paths.appDir(pkg).path) }
            if (!valid) {
                ai.splitSourceDirs = splits.map { it.path }.toTypedArray()
                if (vp.splitNames.size == splits.size && vp.splitNames.none { it == null })
                    Refl.set(ai, ApplicationInfo::class.java, "splitNames", vp.splitNames.map { it!! }.toTypedArray())
            }
            ai.splitPublicSourceDirs = ai.splitSourceDirs
        }
        val abi = meta?.abi.orEmpty()
        if (abi.isNotEmpty()) {
            ai.nativeLibraryDir = paths.libDir(pkg, abi).path
            Refl.set(ai, ApplicationInfo::class.java, "primaryCpuAbi", abi)
        }
        val data = paths.guestData(slot, pkg).path
        ai.dataDir = data
        ai.deviceProtectedDataDir = data
        Refl.set(ai, ApplicationInfo::class.java, "credentialProtectedDataDir", data)
        ai.uid = Process.myUid()
        val libFiles = SharedLibs.resolve(ctx, vp.usesLibraries)
        if (libFiles.isNotEmpty()) ai.sharedLibraryFiles = ((ai.sharedLibraryFiles?.toList() ?: emptyList()) + libFiles).distinct().toTypedArray()
        ai.enabled = true
        ai.flags = (ai.flags or ApplicationInfo.FLAG_INSTALLED) and ApplicationInfo.FLAG_PERSISTENT.inv() and ApplicationInfo.FLAG_TEST_ONLY.inv()
        if (ai.processName.isNullOrEmpty()) ai.processName = pkg
        return ai
    }

    // ---- Bilesen bilgileri ----
    private fun fixComponents(src: PackageInfo, ai: ApplicationInfo, vp: VPackage, flags: Int): PackageInfo {
        val out = copy(src)
        out.applicationInfo = ai
        out.activities = if (flags and PackageManager.GET_ACTIVITIES != 0) src.activities?.map { ActivityInfo(it).also { a -> a.applicationInfo = ai } }?.toTypedArray() else null
        out.services = if (flags and PackageManager.GET_SERVICES != 0) src.services?.map { ServiceInfo(it).also { a -> a.applicationInfo = ai } }?.toTypedArray() else null
        out.receivers = if (flags and PackageManager.GET_RECEIVERS != 0) src.receivers?.map { ActivityInfo(it).also { a -> a.applicationInfo = ai } }?.toTypedArray() else null
        out.providers = if (flags and PackageManager.GET_PROVIDERS != 0) src.providers?.map { ProviderInfo(it).also { a -> a.applicationInfo = ai } }?.toTypedArray() else null
        if (flags and PackageManager.GET_PERMISSIONS == 0) { out.requestedPermissions = null; out.permissions = null }
        return out
    }

    @Suppress("DEPRECATION")
    fun packageInfo(pkg: String, slot: Int, flags: Int): PackageInfo? {
        if (!isInstalled(pkg, slot)) return null
        // Instagram gibi uygulamalar ana iş parçacığında GET_ACTIVITIES|GET_SERVICES... ile defalarca çağırır; her çağrıda
        // yüzlerce bileşenli PackageInfo'yu Parcel ile kopyalamak ana iş parçacığını onlarca sn dondurdu. Sonuç önbelleğe alınır
        // (sistemin kendi PackageInfo önbelleği de örnekleri paylaşır).
        val key = "$pkg#$slot#$flags"
        pkgInfos[key]?.let { return it }
        val vp = getPackage(pkg) ?: return null
        val ai = applicationInfo(pkg, slot) ?: return null
        val out = fixComponents(vp.archiveInfo, ai, vp, flags)
        val m = meta(pkg)
        if (m != null) { out.firstInstallTime = m.installedAt; out.lastUpdateTime = m.installedAt }
        out.packageName = pkg
        pkgInfos[key] = out
        return out
    }

    private fun copy(p: PackageInfo): PackageInfo {
        val parcel = Parcel.obtain()
        try {
            p.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return PackageInfo.CREATOR.createFromParcel(parcel)
        } finally { parcel.recycle() }
    }

    fun activityInfo(cn: ComponentName, slot: Int): ActivityInfo? = find(cn, slot, ComponentKind.ACTIVITY)?.let { toActivityInfo(it.first, it.second, slot, false) }
    fun receiverInfo(cn: ComponentName, slot: Int): ActivityInfo? = find(cn, slot, ComponentKind.RECEIVER)?.let { toActivityInfo(it.first, it.second, slot, true) }
    fun serviceInfo(cn: ComponentName, slot: Int): ServiceInfo? {
        val (vp, pc) = find(cn, slot, ComponentKind.SERVICE) ?: return null
        val ai = sharedAppInfo(vp.packageName, slot) ?: return null
        val raw = vp.archiveInfo.services?.firstOrNull { it.name == pc.name } ?: return null
        return ServiceInfo(raw).also { it.applicationInfo = ai }
    }
    fun providerInfo(cn: ComponentName, slot: Int): ProviderInfo? {
        val (vp, pc) = find(cn, slot, ComponentKind.PROVIDER) ?: return null
        val ai = sharedAppInfo(vp.packageName, slot) ?: return null
        val raw = vp.archiveInfo.providers?.firstOrNull { it.name == pc.name } ?: return null
        return ProviderInfo(raw).also { it.applicationInfo = ai }
    }

    /** Klon bagliysa bind'daki AYNI ApplicationInfo ornegi (LoadedApk aramasi/overlay karsilastirmasi tutarli olsun). */
    private fun sharedAppInfo(pkg: String, slot: Int): ApplicationInfo? {
        val bound = com.clonex.engine.client.VClient.appInfo
        return if (bound != null && com.clonex.engine.client.VClient.pkg == pkg && com.clonex.engine.client.VClient.slot == slot) bound
        else applicationInfo(pkg, slot)
    }

    private fun toActivityInfo(vp: VPackage, pc: ParsedComponent, slot: Int, receiver: Boolean): ActivityInfo? {
        val ai = sharedAppInfo(vp.packageName, slot) ?: return null
        val list = if (receiver) vp.archiveInfo.receivers else vp.archiveInfo.activities
        val raw = list?.firstOrNull { it.name == pc.name } ?: return null
        return ActivityInfo(raw).also { it.applicationInfo = ai }
    }

    private fun find(cn: ComponentName, slot: Int, kind: ComponentKind): Pair<VPackage, ParsedComponent>? {
        if (!isInstalled(cn.packageName, slot)) return null
        val vp = getPackage(cn.packageName) ?: return null
        val name = if (cn.className.startsWith(".")) cn.packageName + cn.className else cn.className
        val pc = vp.component(kind, name) ?: return null
        return vp to pc
    }

    // ---- Intent cozumleme ----
    private fun <T> query(intent: Intent, slot: Int, kind: ComponentKind, build: (VPackage, ParsedComponent) -> T?): List<T> {
        val result = ArrayList<T>()
        val explicit = intent.component
        if (explicit != null) {
            find(explicit, slot, kind)?.let { (vp, pc) -> build(vp, pc)?.let(result::add) }
            return result
        }
        val onlyPkg = intent.`package`
        val resolver = ctx.contentResolver
        for (pkg in packagesInSlot(slot)) {
            if (onlyPkg != null && onlyPkg != pkg) continue
            val vp = getPackage(pkg) ?: continue
            for (pc in vp.components[kind].orEmpty()) {
                if (pc.filters.any { it.match(resolver, intent, true, "VPM") >= 0 }) build(vp, pc)?.let(result::add)
            }
        }
        return result
    }

    fun queryActivities(intent: Intent, slot: Int): List<ActivityInfo> =
        query(intent, slot, ComponentKind.ACTIVITY) { vp, pc -> toActivityInfo(vp, pc, slot, false) }

    fun queryReceivers(intent: Intent, slot: Int): List<ActivityInfo> =
        query(intent, slot, ComponentKind.RECEIVER) { vp, pc -> toActivityInfo(vp, pc, slot, true) }

    fun queryServices(intent: Intent, slot: Int): List<ServiceInfo> =
        query(intent, slot, ComponentKind.SERVICE) { vp, pc ->
            val ai = applicationInfo(vp.packageName, slot) ?: return@query null
            vp.archiveInfo.services?.firstOrNull { it.name == pc.name }?.let { ServiceInfo(it).also { s -> s.applicationInfo = ai } }
        }

    fun resolveActivity(intent: Intent, slot: Int): ActivityInfo? = queryActivities(intent, slot).firstOrNull()
    fun resolveService(intent: Intent, slot: Int): ServiceInfo? = queryServices(intent, slot).firstOrNull()

    fun resolveProvider(authority: String, slot: Int): ProviderInfo? {
        for (pkg in packagesInSlot(slot)) {
            val vp = getPackage(pkg) ?: continue
            val raw = vp.archiveInfo.providers?.firstOrNull { p -> p.authority?.split(';')?.contains(authority) == true } ?: continue
            val ai = applicationInfo(pkg, slot) ?: continue
            return ProviderInfo(raw).also { it.applicationInfo = ai }
        }
        return null
    }

    /** Slotlardan herhangi birinde bu otorite bir klona ait mi? (slot, paket) dondurur. */
    fun findProviderOwner(authority: String): Pair<Int, ProviderInfo>? {
        for (inst in store.all()) {
            resolveProvider(authority, inst.slot)?.let { if (it.packageName == inst.pkg) return inst.slot to it }
        }
        return null
    }

    fun launchIntent(pkg: String): Intent? {
        val vp = getPackage(pkg) ?: return null
        val act = vp.launcherActivity ?: return null
        return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(ComponentName(pkg, act))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
