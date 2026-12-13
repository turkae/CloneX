package com.clonex.engine.pm

import android.content.Context
import java.io.File

/**
 * Manifestteki <uses-library> girdilerini sistemdeki jar yollarina cevirir (org.apache.http.legacy, android.test.base, ...).
 * Sistem PackageManager'a kayitli olmayan klon icin bu kutuphaneler sinif yolunda olmaz: hedef SDK >= 28 uygulamalari
 * (Instagram: org.apache.http.entity.InputStreamEntity) NoClassDefFoundError ile dusar.
 */
object SharedLibs {
    private val dirs = listOf("/system/framework", "/system_ext/framework", "/product/framework", "/vendor/framework")

    fun resolve(ctx: Context?, names: Collection<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (n in names) {
            val hit = dirs.map { File(it, "$n.jar") }.firstOrNull { it.isFile && it.canRead() }
                ?: fromPackageManager(ctx, n)
            if (hit != null) out.add(hit.path)
        }
        return out.toList()
    }

    private fun fromPackageManager(ctx: Context?, name: String): File? = try {
        val libs = ctx?.packageManager?.getSharedLibraries(0).orEmpty()
        libs.filter { it.name == name }.firstNotNullOfOrNull { l ->
            val p = try { l.javaClass.getMethod("getPath").invoke(l) as? String } catch (_: Throwable) { null }
            p?.let(::File)?.takeIf { it.isFile && it.canRead() && it.name.endsWith(".jar") }
        }
    } catch (_: Throwable) { null }
}
