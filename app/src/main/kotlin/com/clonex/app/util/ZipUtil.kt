package com.clonex.app.util

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Klon verisi yedegi: meta.txt + files/<goreli yol>. Geri yuklemede zip-slip korumasi vardir. */
object ZipUtil {
    const val META = "meta.txt"
    private const val PREFIX = "files/"

    fun zipDir(base: File, out: OutputStream, header: String) {
        ZipOutputStream(out.buffered()).use { z ->
            z.putNextEntry(ZipEntry(META)); z.write(header.toByteArray()); z.closeEntry()
            base.walkTopDown().forEach { f ->
                if (f == base) return@forEach
                val rel = f.relativeTo(base).path.replace(File.separatorChar, '/')
                if (f.isDirectory) {
                    z.putNextEntry(ZipEntry("$PREFIX$rel/")); z.closeEntry()
                } else if (f.isFile) {
                    z.putNextEntry(ZipEntry(PREFIX + rel))
                    f.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
        }
    }

    /** Basligi (meta.txt) dondurur. `expect` null degilse baslik onunla baslamiyorsa hicbir sey cikarmaz. */
    fun unzipTo(base: File, input: InputStream, expect: ((String) -> Boolean)? = null): String? {
        val baseCanon = base.canonicalFile
        var header: String? = null
        ZipInputStream(input.buffered()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (e.name == META) {
                    header = z.readBytes().toString(Charsets.UTF_8)
                    if (expect != null && !expect(header!!)) return header
                } else if (e.name.startsWith(PREFIX) && header != null) {
                    val target = File(baseCanon, e.name.removePrefix(PREFIX)).canonicalFile
                    require(target.path == baseCanon.path || target.path.startsWith(baseCanon.path + File.separator)) {
                        "Gecersiz yedek girdisi: ${e.name}"
                    }
                    if (e.isDirectory) target.mkdirs() else {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { z.copyTo(it) }
                    }
                }
                z.closeEntry()
                e = z.nextEntry
            }
        }
        return header
    }
}
