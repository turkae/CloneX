package com.clonex.engine.core

import java.io.File
import java.io.RandomAccessFile

/**
 * 8 sanal surec (:v0..:v7) havuzunun surecler arasi paylasilan tablosu.
 * Dosya kilidi (FileChannel.lock) ile atomik okunur/yazilir; saf java.io: JVM'de test edilir.
 */
class ProcessTable(
    private val tableFile: File,
    private val lockFile: File,
    val size: Int = POOL_SIZE,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Entry(val index: Int, val pkg: String, val slot: Int, val pid: Int, val assignedAt: Long, val lastUsed: Long)

    /** Tahsis sonucu: hangi surec, ve varsa zorla durdurulmasi gereken eski surec. */
    data class Allocation(val index: Int, val evictedPid: Int, val alreadyAssigned: Boolean)

    fun acquire(pkg: String, slot: Int, isAlive: (Int) -> Boolean): Allocation = locked { entries ->
        val now = clock()
        val existing = entries.indexOfFirst { it?.pkg == pkg && it.slot == slot }
        if (existing >= 0) {
            entries[existing] = entries[existing]!!.copy(lastUsed = now)
            return@locked Allocation(existing, 0, true)
        }
        fun assign(i: Int, evicted: Int): Allocation {
            entries[i] = Entry(i, pkg, slot, 0, now, now)
            return Allocation(i, evicted, false)
        }
        val free = entries.indexOfFirst { it == null }
        if (free >= 0) return@locked assign(free, 0)
        // Olu surecler (pid yok veya canli degil; yeni tahsis edilmisse 15 sn koru)
        val dead = entries.indexOfFirst { e ->
            e != null && ((e.pid == 0 && now - e.assignedAt > PENDING_GRACE_MS) || (e.pid != 0 && !isAlive(e.pid)))
        }
        if (dead >= 0) return@locked assign(dead, 0)
        // Hepsi canli: en az kullanilani (LRU) cikar.
        val lru = entries.filterNotNull().minByOrNull { it.lastUsed }!!
        assign(lru.index, lru.pid)
    }

    fun registerPid(index: Int, pkg: String, slot: Int, pid: Int): Boolean = locked { entries ->
        val e = entries.getOrNull(index)
        if (e != null && e.pkg == pkg && e.slot == slot) {
            entries[index] = e.copy(pid = pid, lastUsed = clock()); true
        } else false
    }

    fun lookup(pkg: String, slot: Int): Entry? = locked { it.firstOrNull { e -> e?.pkg == pkg && e.slot == slot } }
    fun owner(index: Int): Entry? = locked { it.getOrNull(index) }
    fun snapshot(): List<Entry?> = locked { it.toList() }

    fun release(index: Int) { locked { if (index in it.indices) it[index] = null } }
    fun releaseByPid(pid: Int) { locked { e -> for (i in e.indices) if (e[i]?.pid == pid) e[i] = null } }

    fun clear() { locked { e -> for (i in e.indices) e[i] = null } }

    /**
     * Iki katmanli kilit: (1) surec ICI iplikler synchronized ile siralanir; (2) surecler ARASI FileChannel kilidi.
     * FileChannel.lock() ayni JVM'de baska bir iplik zaten kilidi tutarken OverlappingFileLockException firlatir
     * (JVM kilitleri surec bazlidir, iplik bazli degil): ikinci katman olmadan ayni surecteki iki cagri cokerdi.
     */
    private fun <T> locked(block: (Array<Entry?>) -> T): T = synchronized(PROCESS_LOCK) {
        lockFile.parentFile?.mkdirs()
        RandomAccessFile(lockFile, "rw").use { raf ->
            raf.channel.lock().use {
                val entries = read()
                val result = block(entries)
                write(entries)
                result
            }
        }
    }

    private fun read(): Array<Entry?> {
        val arr = arrayOfNulls<Entry>(size)
        if (!tableFile.exists()) return arr
        tableFile.forEachLine { line ->
            val p = line.split('|')
            if (p.size == 6) {
                val i = p[0].toIntOrNull() ?: return@forEachLine
                if (i in 0 until size) {
                    arr[i] = Entry(i, p[1], p[2].toIntOrNull() ?: return@forEachLine, p[3].toIntOrNull() ?: 0,
                        p[4].toLongOrNull() ?: 0, p[5].toLongOrNull() ?: 0)
                }
            }
        }
        return arr
    }

    private fun write(entries: Array<Entry?>) {
        val tmp = File(tableFile.path + ".tmp")
        tmp.writeText(entries.filterNotNull().joinToString("\n") { "${it.index}|${it.pkg}|${it.slot}|${it.pid}|${it.assignedAt}|${it.lastUsed}" })
        if (!tmp.renameTo(tableFile)) { tableFile.delete(); tmp.renameTo(tableFile) }
    }

    companion object {
        private val PROCESS_LOCK = Any()
        const val POOL_SIZE = 8
        const val PENDING_GRACE_MS = 15_000L
    }
}
