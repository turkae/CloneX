package com.clonex.app

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clonex.app.data.AppEntry
import com.clonex.app.data.CloneEntity
import com.clonex.app.data.CloneRepository
import com.clonex.app.data.VaultPrefs
import com.clonex.app.util.Shortcuts
import com.clonex.engine.VirtualCore
import com.clonex.engine.core.CloneSettings
import com.clonex.engine.core.ProcessTable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class Live(
    val running: List<VirtualCore.RunningClone> = emptyList(),
    val pool: List<ProcessTable.Entry?> = emptyList(),
    val ramTotalMb: Long = 0, val ramFreeMb: Long = 0,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app
    val repo = CloneRepository(app)
    val prefs = VaultPrefs(app)

    val clones: StateFlow<List<CloneEntity>> = repo.clones.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Calisan sanal surecler + RAM: yalnizca ekranda gozlenirken 2 sn'de bir guncellenir. */
    val live: StateFlow<Live> = flow {
        while (true) {
            val mi = ActivityManager.MemoryInfo()
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
            emit(Live(VirtualCore.runningClones(), VirtualCore.processes.snapshot(), mi.totalMem shr 20, mi.availMem shr 20))
            delay(2000)
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Live())

    val messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    var busy by mutableStateOf<String?>(null); private set
    var apps by mutableStateOf<List<AppEntry>>(emptyList()); private set
    var appsLoading by mutableStateOf(false); private set

    init { viewModelScope.launch { repo.reconcile() } }

    private fun say(s: String) { messages.tryEmit(s) }

    fun loadApps(includeSystem: Boolean) = viewModelScope.launch {
        appsLoading = true
        apps = repo.installedApps(includeSystem)
        appsLoading = false
    }

    fun addClones(pkgs: List<String>, done: () -> Unit) = viewModelScope.launch {
        val errors = repo.addClones(pkgs) { busy = "Klonlanıyor: $it…" }
        busy = null
        if (errors.isEmpty()) say("${pkgs.size} klon oluşturuldu") else say(errors.entries.joinToString("\n") { "${it.key}: ${it.value}" })
        if (errors.size < pkgs.size) done()
    }

    fun launch(activity: android.app.Activity, e: CloneEntity) = viewModelScope.launch(Dispatchers.IO) {
        VirtualCore.launch(e.pkg, e.slot, activity)?.let { say("Başlatılamadı: $it") }
    }

    fun pinShortcut(e: CloneEntity) {
        say(if (Shortcuts.pin(ctx, e)) "Ana ekrana eklemek için onaylayın" else "Bu başlatıcı kısayol eklemeyi desteklemiyor")
    }

    fun forceStop(e: CloneEntity) = viewModelScope.launch { repo.forceStop(e); say("${e.name} durduruldu") }
    fun forceStop(pkg: String, slot: Int) = viewModelScope.launch { repo.find(pkg, slot)?.let { repo.forceStop(it); say("${it.name} durduruldu") } }

    fun clearCache(e: CloneEntity) = viewModelScope.launch { say("${e.name}: ${fmt(repo.clearCache(e))} önbellek temizlendi") }
    fun clearCache(pkg: String, slot: Int) = viewModelScope.launch { repo.find(pkg, slot)?.let { clearCache(it) } }
    fun resetData(e: CloneEntity) = viewModelScope.launch { repo.resetData(e); say("${e.name} verileri sıfırlandı") }
    fun delete(e: CloneEntity) = viewModelScope.launch { repo.remove(e); say("${e.name} silindi") }
    fun killAll() = viewModelScope.launch { repo.killAll(); say("Tüm klonlar durduruldu") }

    fun rename(e: CloneEntity, name: String, camouflage: String) = viewModelScope.launch { repo.rename(e, name, camouflage); say("Kaydedildi") }
    fun setLocked(e: CloneEntity, v: Boolean) = viewModelScope.launch {
        repo.setLocked(e, v); say(if (v) "${e.name} kilitlendi" else "Kilit kaldırıldı")
    }

    fun settingsOf(e: CloneEntity): CloneSettings = repo.settings(e)
    fun saveSettings(e: CloneEntity, s: CloneSettings) = viewModelScope.launch {
        repo.saveSettings(e, s); say("Gizlilik ayarları kaydedildi — klon yeniden başlatılınca uygulanır")
    }

    fun backup(e: CloneEntity, uri: Uri) = viewModelScope.launch {
        busy = "Yedekleniyor…"
        try { repo.backup(e, uri); say("${e.name} yedeklendi") } catch (t: Throwable) { say("Yedekleme başarısız: ${t.message}") }
        busy = null
    }

    fun restore(e: CloneEntity, uri: Uri) = viewModelScope.launch {
        busy = "Geri yükleniyor…"
        try {
            say(if (repo.restore(e, uri)) "${e.name} geri yüklendi" else "Bu yedek farklı bir uygulamaya ait")
        } catch (t: Throwable) { say("Geri yükleme başarısız: ${t.message}") }
        busy = null
    }

    companion object {
        fun fmt(b: Long): String = when {
            b >= 1L shl 30 -> "%.1f GB".format(b / (1024.0 * 1024 * 1024))
            b >= 1L shl 20 -> "%.1f MB".format(b / (1024.0 * 1024))
            b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
            else -> "$b B"
        }
    }
}
