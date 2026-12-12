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

    fun latestTime(): Long = latest()?.time ?: 0L

    fun dismissAll() { dir.listFiles { x -> x.name.startsWith("report_") }?.forEach { it.delete() } }

    private fun trim() {
        val all = dir.listFiles { x -> x.name.startsWith("report_") && x.name.endsWith(".txt") }?.sortedBy { it.lastModified() } ?: return
        all.dropLast(10).forEach { it.delete() }
    }
}
