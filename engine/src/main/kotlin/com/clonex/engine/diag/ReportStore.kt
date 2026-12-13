package com.clonex.engine.diag

import java.io.File

/** Tanilama raporlarinin dosya deposu (saf java.io; surecler arasi paylasilir). */
class ReportStore(private val dir: File) {
    data class Report(val file: File, val text: String, val time: Long)

    fun write(text: String, now: Long = System.currentTimeMillis()): File {
        dir.mkdirs()
        val f = File(dir, "report_${now}_${(Math.random() * 1000).toInt()}.txt")
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        trim()
        return f
    }

    /** En yeni (henuz kapatilmamis) rapor. */
    fun latest(): Report? {
        val f = dir.listFiles { x -> x.name.startsWith("report_") && x.name.endsWith(".txt") }?.maxByOrNull { it.lastModified() } ?: return null
        return try { Report(f, f.readText(), f.lastModified()) } catch (_: Exception) { null }
    }

    /**
     * Ayni "patlama"daki (son rapordan [windowMs] oncesine kadar) raporlari kronolojik birlestirir: ilk rapor KOK
     * neden olur; sonraki raporlar (or. yutulan hatanin ardindan gelen yasam dongusu hatasi) altina eklenir.
     */
    fun combined(windowMs: Long = 120_000L): Report? {
        val all = dir.listFiles { x -> x.name.startsWith("report_") && x.name.endsWith(".txt") }?.sortedBy { it.lastModified() } ?: return null
        if (all.isEmpty()) return null
        val newest = all.last().lastModified()
        val burst = all.filter { newest - it.lastModified() <= windowMs }
        return try {
            if (burst.size == 1) return Report(burst[0], burst[0].readText(), newest)
            val sb = StringBuilder(burst.first().readText())
            for ((i, f) in burst.drop(1).withIndex()) {
                var t = f.readText()
                t.indexOf("Son günlük satırları:").let { if (it > 0) t = t.substring(0, it) }
                sb.append("\n\n===== Sonraki rapor ${i + 2}/${burst.size} =====\n").append(t.take(3500))
            }
            Report(all.last(), sb.toString().take(14_000), newest)
        } catch (_: Exception) { null }
    }

    /** Tum raporlar, en yeni basta (zaman damgali). */
    fun all(): List<Report> = (dir.listFiles { x -> x.name.startsWith("report_") && x.name.endsWith(".txt") } ?: emptyArray())
        .sortedByDescending { it.lastModified() }
        .mapNotNull { f -> try { Report(f, f.readText(), f.lastModified()) } catch (_: Exception) { null } }

    fun latestTime(): Long = latest()?.time ?: 0L

    fun dismissAll() { dir.listFiles { x -> x.name.startsWith("report_") }?.forEach { it.delete() } }

    private fun trim() {
        val all = dir.listFiles { x -> x.name.startsWith("report_") && x.name.endsWith(".txt") }?.sortedBy { it.lastModified() } ?: return
        all.dropLast(60).forEach { it.delete() }
    }
}
