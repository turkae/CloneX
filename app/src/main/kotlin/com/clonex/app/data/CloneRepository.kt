package com.clonex.app.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import com.clonex.app.util.IconStore
import com.clonex.app.util.Shortcuts
import com.clonex.app.util.ZipUtil
import com.clonex.engine.VirtualCore
import com.clonex.engine.core.CloneSettings
import com.clonex.engine.pm.InstallException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class Category(val title: String) {
    ALL("Tümü"), SOCIAL("Sosyal"), GAME("Oyun"), MEDIA("Medya"), TOOLS("İş & Araçlar"), OTHER("Diğer")
}

data class AppEntry(val pkg: String, val label: String, val sizeBytes: Long, val category: Category, val isSystem: Boolean)

/** Arayuz verisi (Room) ile motor durumunu (VirtualCore) birlestirir. Motor API'lerine yalnizca genel arayuzlerle erisir. */
class CloneRepository(private val ctx: Context) {
    private val dao = AppDb.get(ctx).clones()
    val clones get() = dao.observe()

    suspend fun installedApps(includeSystem: Boolean): List<AppEntry> = withContext(Dispatchers.IO) {
        val pm = ctx.packageManager
        pm.getInstalledApplications(0).asSequence()
            .filter { it.packageName != ctx.packageName }
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
            .filter { includeSystem || it.flags and ApplicationInfo.FLAG_SYSTEM == 0 || it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0 }
            .map {
                AppEntry(
                    it.packageName, pm.getApplicationLabel(it).toString(), File(it.sourceDir).length(), categoryOf(it),
                    it.flags and ApplicationInfo.FLAG_SYSTEM != 0 && it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0,
                )
            }
            .sortedBy { it.label.lowercase() }.toList()
    }

    @Suppress("DEPRECATION")
    private fun categoryOf(ai: ApplicationInfo): Category = when {
        ai.flags and ApplicationInfo.FLAG_IS_GAME != 0 || ai.category == ApplicationInfo.CATEGORY_GAME -> Category.GAME
        ai.category == ApplicationInfo.CATEGORY_SOCIAL -> Category.SOCIAL
        ai.category in listOf(ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE) -> Category.MEDIA
        ai.category in listOf(ApplicationInfo.CATEGORY_PRODUCTIVITY, ApplicationInfo.CATEGORY_NEWS, ApplicationInfo.CATEGORY_MAPS) -> Category.TOOLS
        else -> Category.OTHER
    }

    /** Motor ile Room kayitlarini eslestirir (motorda olup Room'da olmayani ekler, tersini siler). */
    suspend fun reconcile() = withContext(Dispatchers.IO) {
        val engine = VirtualCore.instances()
        val rows = dao.all()
        for (i in engine) if (rows.none { it.pkg == i.pkg && it.slot == i.slot }) {
            val label = labelOf(i.pkg)
            dao.upsert(CloneEntity(i.pkg, i.slot, "$label #${i.slot}", label, createdAt = i.createdAt))
        }
        for (r in rows) if (engine.none { it.pkg == r.pkg && it.slot == r.slot }) dao.delete(r.pkg, r.slot)
    }

    private fun labelOf(pkg: String): String = try {
        val pm = ctx.packageManager; pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { VirtualCore.vpm.meta(pkg)?.label ?: pkg }

    /** Her seçili uygulama icin YENI bir yuva olusturur (ayni uygulama tekrar secilebilir). Hatalari paket->mesaj dondurur. */
    suspend fun addClones(pkgs: List<String>, progress: (String) -> Unit): Map<String, String> = withContext(Dispatchers.IO) {
        val errors = LinkedHashMap<String, String>()
        for (p in pkgs) {
            val label = labelOf(p)
            progress(label)
            try {
                val inst = VirtualCore.addClone(p)
                val name = "$label #${inst.slot}"
                dao.upsert(CloneEntity(p, inst.slot, name, label))
                VirtualCore.updateSettings(p, inst.slot, VirtualCore.settings(p, inst.slot).copy(label = name))
            } catch (e: InstallException) { errors[label] = e.message ?: "Kurulamadı" }
            catch (t: Throwable) { errors[label] = t.message ?: t.javaClass.simpleName }
        }
        errors
    }

    suspend fun remove(e: CloneEntity) = withContext(Dispatchers.IO) {
        VirtualCore.removeClone(e.pkg, e.slot); dao.delete(e.pkg, e.slot); Shortcuts.remove(ctx, e); IconStore.invalidate(e.pkg)
    }

    suspend fun find(pkg: String, slot: Int) = withContext(Dispatchers.IO) { dao.find(pkg, slot) }

    suspend fun rename(e: CloneEntity, name: String, camouflage: String): CloneEntity = withContext(Dispatchers.IO) {
        val n = e.copy(name = name.ifBlank { e.name }, camouflage = camouflage)
        dao.upsert(n)
        val s = VirtualCore.settings(e.pkg, e.slot)
        if (s.label.isBlank() || s.label == e.name) VirtualCore.updateSettings(e.pkg, e.slot, s.copy(label = n.name))
        IconStore.invalidate(e.pkg); Shortcuts.refresh(ctx, n)
        n
    }

    suspend fun setLocked(e: CloneEntity, locked: Boolean) = withContext(Dispatchers.IO) { dao.upsert(e.copy(locked = locked)) }

    fun settings(e: CloneEntity) = VirtualCore.settings(e.pkg, e.slot)
    suspend fun saveSettings(e: CloneEntity, s: CloneSettings) = withContext(Dispatchers.IO) { VirtualCore.updateSettings(e.pkg, e.slot, s) }

    suspend fun forceStop(e: CloneEntity) = withContext(Dispatchers.IO) { VirtualCore.killClone(e.pkg, e.slot) }
    suspend fun clearCache(e: CloneEntity): Long = withContext(Dispatchers.IO) { VirtualCore.clearCache(e.pkg, e.slot) }
    suspend fun resetData(e: CloneEntity) = withContext(Dispatchers.IO) { VirtualCore.resetData(e.pkg, e.slot) }
    suspend fun killAll() = withContext(Dispatchers.IO) { VirtualCore.killAll() }

    private fun base(e: CloneEntity) = VirtualCore.paths.guestBase(e.slot, e.pkg)

    /** Yedekten once klon durdurulur (veritabani tutarliligi). */
    suspend fun backup(e: CloneEntity, uri: Uri) = withContext(Dispatchers.IO) {
        VirtualCore.killClone(e.pkg, e.slot)
        val vc = VirtualCore.vpm.meta(e.pkg)?.versionCode ?: 0
        ctx.contentResolver.openOutputStream(uri, "w")!!.use { ZipUtil.zipDir(base(e), it, "CLONEX1|${e.pkg}|${e.slot}|$vc") }
    }

    /** @return true: geri yüklendi, false: yedek baska bir uygulamaya ait. */
    suspend fun restore(e: CloneEntity, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        VirtualCore.killClone(e.pkg, e.slot)
        val b = base(e)
        val tmp = File(b.parentFile, "${e.pkg}.restore_tmp").also { it.deleteRecursively(); it.mkdirs() }
        try {
            val header = ctx.contentResolver.openInputStream(uri)!!.use { ZipUtil.unzipTo(tmp, it) { h -> h.startsWith("CLONEX1|${e.pkg}|") } }
            if (header == null || !header.startsWith("CLONEX1|${e.pkg}|")) return@withContext false
            b.deleteRecursively()
            if (!tmp.renameTo(b)) throw IllegalStateException("Geri yükleme dizini taşınamadı")
            VirtualCore.paths.prepareGuestDirs(e.slot, e.pkg)
            true
        } finally { tmp.deleteRecursively() }
    }
}
