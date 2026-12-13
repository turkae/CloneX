package com.clonex.engine.core

import java.io.File

/** Klon ornegi: (paket, slot). Ayni paket farkli slotlarda birden cok kez klonlanabilir. */
data class CloneInstance(val pkg: String, val slot: Int, val createdAt: Long = System.currentTimeMillis())

/** Klon ornekleri kaydi (TSV). Saf java.io. */
class InstanceStore(private val file: File) {
    // Dosya degismedikce (boyut + degisim zamani ayni) yeniden okunmaz: PackageManager proxy'si saniyede yuzlerce kez sorar.
    private var cached: List<CloneInstance> = emptyList()
    private var cachedStamp = ""

    @Synchronized
    fun all(): List<CloneInstance> {
        if (!file.exists()) { cachedStamp = ""; cached = emptyList(); return emptyList() }
        val stamp = "${file.lastModified()}:${file.length()}"
        if (stamp == cachedStamp) return cached
        val parsed = read()
        cached = parsed; cachedStamp = stamp
        return parsed
    }

    private fun read(): List<CloneInstance> {
        return file.readLines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 3) null else {
                val slot = p[1].toIntOrNull() ?: return@mapNotNull null
                CloneInstance(p[0], slot, p[2].toLongOrNull() ?: 0L)
            }
        }
    }

    @Synchronized
    fun contains(pkg: String, slot: Int) = all().any { it.pkg == pkg && it.slot == slot }

    /** Bu paket icin kullanilmayan en kucuk slot numarasini (1'den baslar) dondurur. */
    @Synchronized
    fun nextFreeSlot(pkg: String): Int {
        val used = all().filter { it.pkg == pkg }.map { it.slot }.toSet()
        var s = 1
        while (s in used) s++
        return s
    }

    @Synchronized
    fun add(inst: CloneInstance): Boolean {
        val list = all()
        if (list.any { it.pkg == inst.pkg && it.slot == inst.slot }) return false
        save(list + inst)
        return true
    }

    @Synchronized
    fun remove(pkg: String, slot: Int): Boolean {
        val list = all()
        val rest = list.filterNot { it.pkg == pkg && it.slot == slot }
        if (rest.size == list.size) return false
        save(rest)
        return true
    }

    private fun save(list: List<CloneInstance>) {
        cachedStamp = ""
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(list.joinToString("\n") { "${it.pkg}\t${it.slot}\t${it.createdAt}" })
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}
