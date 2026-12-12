package com.clonex.engine.pm

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.clonex.engine.compat.DexGuard
import com.clonex.engine.core.VirtualPaths
import java.io.File
import java.io.FileOutputStream
import java.util.Properties
import java.util.zip.ZipFile

class InstallException(message: String, val reason: Reason) : Exception(message) {
    enum class Reason { NOT_INSTALLED, SELF, ABI_MISMATCH, IO, PARSE }
}

/** Kurulu bir uygulamanin APK'larini (split'ler dahil) ve native kutuphanelerini sanal depoya kopyalar. */
object VAppInstaller {

    @Suppress("DEPRECATION")
    fun install(ctx: Context, paths: VirtualPaths, pkg: String): VAppMeta {
        if (pkg == ctx.packageName) throw InstallException("Uygulamanin kendisi klonlanamaz", InstallException.Reason.SELF)
        val src: ApplicationInfo = try {
            ctx.packageManager.getApplicationInfo(pkg, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            throw InstallException("Paket kurulu degil: $pkg", InstallException.Reason.NOT_INSTALLED)
        }
        val sources = ArrayList<File>().apply {
            add(File(src.sourceDir))
            src.splitSourceDirs?.forEach { add(File(it)) }
        }
        val dir = paths.appDir(pkg).apply { mkdirs() }
        val abi = selectAbi(sources)

        // 1) APK'lari kopyala (base.apk + split_N.apk), sinif yukleyiciden once salt-okunur yap.
        sources.forEachIndexed { i, f ->
            val dest = if (i == 0) paths.baseApk(pkg) else File(dir, "split_$i.apk")
            copyIfChanged(f, dest)
            DexGuard.protect(dest)
        }
        // Eski, artik olmayan split'leri temizle
        dir.listFiles { _, n -> n.startsWith("split_") && n.endsWith(".apk") }?.forEach {
            val idx = it.name.removePrefix("split_").removeSuffix(".apk").toIntOrNull() ?: return@forEach
            if (idx >= sources.size) { DexGuard.unprotect(it); it.delete() }
        }

        // 2) Native kutuphaneleri cikar
        if (abi.hasLibs) extractLibs(sources, paths.libDir(pkg, abi.abi), abi.abi)

        // 3) Meta
        val label = try { ctx.packageManager.getApplicationLabel(src).toString() } catch (_: Throwable) { pkg }
        val pi = ctx.packageManager.getPackageInfo(pkg, 0)
        val vcode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else pi.versionCode.toLong()
        val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val meta = VAppMeta(pkg, label, pi.versionName ?: "", vcode, abi.abi, System.currentTimeMillis(), size, sources.size - 1)
        writeMeta(paths, meta)
        return meta
    }

    fun uninstall(paths: VirtualPaths, pkg: String) {
        val d = paths.appDir(pkg)
        d.walkTopDown().forEach { DexGuard.unprotect(it) }
        d.deleteRecursively()
    }

    fun readMeta(paths: VirtualPaths, pkg: String): VAppMeta? {
        val f = paths.appMeta(pkg)
        if (!f.exists()) return null
        return try {
            val p = Properties().also { pr -> f.inputStream().use(pr::load) }
            VAppMeta(
                pkg, p.getProperty("label", pkg), p.getProperty("versionName", ""),
                p.getProperty("versionCode", "0").toLong(), p.getProperty("abi", ""),
                p.getProperty("installedAt", "0").toLong(), p.getProperty("size", "0").toLong(),
                p.getProperty("splitCount", "0").toInt(),
            )
        } catch (_: Exception) { null }
    }

    private fun writeMeta(paths: VirtualPaths, m: VAppMeta) {
        val p = Properties()
        p["label"] = m.label; p["versionName"] = m.versionName; p["versionCode"] = m.versionCode.toString()
        p["abi"] = m.abi; p["installedAt"] = m.installedAt.toString(); p["size"] = m.sizeBytes.toString()
        p["splitCount"] = m.splitCount.toString()
        paths.appMeta(m.pkg).outputStream().use { p.store(it, null) }
    }

    private class AbiChoice(val abi: String, val hasLibs: Boolean)

    private fun selectAbi(sources: List<File>): AbiChoice {
        val supported = (if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS).toList()
        val present = HashSet<String>()
        for (f in sources) try {
            ZipFile(f).use { z ->
                val e = z.entries()
                while (e.hasMoreElements()) {
                    val n = e.nextElement().name
                    if (n.startsWith("lib/") && n.endsWith(".so")) present.add(n.split('/')[1])
                }
            }
        } catch (e: Exception) { throw InstallException("APK okunamadi: ${f.name}", InstallException.Reason.IO) }
        if (present.isEmpty()) return AbiChoice(supported.firstOrNull() ?: Build.SUPPORTED_ABIS[0], false)
        val chosen = supported.firstOrNull { it in present }
            ?: throw InstallException(
                "Uygulama yalnizca ${present.joinToString()} icin native kod iceriyor; bu surec ${if (Process.is64Bit()) "64" else "32"} bit.",
                InstallException.Reason.ABI_MISMATCH,
            )
        return AbiChoice(chosen, true)
    }

    private fun extractLibs(sources: List<File>, dest: File, abi: String) {
        dest.mkdirs()
        val prefix = "lib/$abi/"
        for (f in sources) ZipFile(f).use { z ->
            val e = z.entries()
            while (e.hasMoreElements()) {
                val entry = e.nextElement()
                if (entry.isDirectory || !entry.name.startsWith(prefix) || !entry.name.endsWith(".so")) continue
                val out = File(dest, entry.name.substring(prefix.length))
                if (out.name.contains('/') || out.name.contains("..")) continue
                if (out.exists() && out.length() == entry.size) { DexGuard.protect(out); continue }
                DexGuard.unprotect(out)
                val tmp = File(out.path + ".tmp")
                z.getInputStream(entry).use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o) } }
                if (!tmp.renameTo(out)) throw InstallException("Kutuphane yazilamadi: ${out.name}", InstallException.Reason.IO)
                DexGuard.protect(out)
            }
        }
    }

    private fun copyIfChanged(src: File, dest: File) {
        if (dest.exists() && dest.length() == src.length() && dest.lastModified() >= src.lastModified()) return
        DexGuard.unprotect(dest)
        val tmp = File(dest.path + ".tmp")
        try {
            src.inputStream().use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o) } }
        } catch (e: Exception) {
            tmp.delete()
            throw InstallException("APK kopyalanamadi: ${src.name} (${e.message})", InstallException.Reason.IO)
        }
        dest.delete()
        if (!tmp.renameTo(dest)) throw InstallException("APK yazilamadi: ${dest.name}", InstallException.Reason.IO)
    }
}
