package com.clonex.engine.compat

import java.io.File

/**
 * Android 14+ "Writable dex file is not allowed" korumasi: sinif yukleyiciye verilecek her
 * .apk/.dex/.jar/.oat/.odex/.vdex/.art dosyasi (ve .so kutuphaneleri) salt-okunur olmalidir.
 */
object DexGuard {
    private val EXT = setOf("apk", "dex", "jar", "zip", "oat", "odex", "vdex", "art", "so")

    fun protect(file: File): Boolean {
        if (!file.exists()) return false
        // Zaten salt-okunur ise tekrar yazma. setReadOnly() tum yazma bitlerini kaldirir.
        return !file.canWrite() || file.setReadOnly()
    }

    /** Dizindeki tum yurutulebilir kod dosyalarini ozyinelemeli olarak korur. */
    fun protectTree(dir: File): Int {
        var n = 0
        dir.walkTopDown().forEach { f ->
            if (f.isFile && f.extension.lowercase() in EXT && protect(f)) n++
        }
        return n
    }

    /** Korumayi kaldir (silme/guncelleme oncesi, dizin izinleri yetmezse). */
    fun unprotect(file: File) { file.setWritable(true, true) }
}
