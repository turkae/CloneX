package com.clonex.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.clonex.app.MainViewModel
import com.clonex.app.theme.C
import com.clonex.engine.core.ProcessTable

/** Görev & Bellek Yöneticisi: :v0..:v7 sanal süreçlerinin canlı RAM kullanımı. */
@Composable
fun TasksScreen(vm: MainViewModel) {
    val live by vm.live.collectAsStateCompat()
    val clones by vm.clones.collectAsStateCompat()
    val totalKb = live.running.sumOf { it.pssKb }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)) {
        item { TitleRow("Görev Yöneticisi") { if (live.running.isNotEmpty()) Badge("${live.running.size} süreç") } }
        item {
            SectionCard(Modifier.padding(horizontal = 16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OneLine("Klonların toplam RAM kullanımı", color = C.Muted, size = 12)
                    OneLine("%.0f MB".format(totalKb / 1024.0), color = C.Emerald, size = 30)
                    val used = (live.ramTotalMb - live.ramFreeMb).coerceAtLeast(0)
                    val frac = if (live.ramTotalMb > 0) used.toFloat() / live.ramTotalMb else 0f
                    LinearProgressIndicator({ frac }, Modifier.fillMaxWidth(), color = C.Cyan, trackColor = C.CardHi)
                    OneLine("Cihaz: $used / ${live.ramTotalMb} MB kullanımda", color = C.Muted, size = 12)
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OneLine("Süreç havuzu (:v0 – :v7)", color = C.Muted, size = 12)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (i in 0 until ProcessTable.POOL_SIZE) {
                        val e = live.pool.getOrNull(i)
                        val alive = e != null && live.running.any { it.index == i }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Dot(if (alive) C.Emerald else if (e != null) C.Cyan else C.Outline)
                            OneLine("v$i", color = C.Muted, size = 10)
                        }
                    }
                }
            }
        }
        if (live.running.isEmpty()) item {
            OneLine("Çalışan sanal süreç yok", color = C.Muted, modifier = Modifier.padding(24.dp))
        }
        items(live.running, key = { it.index }) { r ->
            val name = clones.firstOrNull { it.pkg == r.pkg && it.slot == r.slot }?.name ?: "${r.pkg} #${r.slot}"
            SectionCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            OneLine(name, color = C.Text, size = 16)
                            OneLine(":v${r.index} · pid ${r.pid}", color = C.Muted, size = 12)
                        }
                        Badge("%.0f MB".format(r.pssKb / 1024.0))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton("Zorla Durdur", Modifier.weight(1f), danger = true) { vm.forceStop(r.pkg, r.slot) }
                        GhostButton("Önbelleği Temizle", Modifier.weight(1f)) { vm.clearCache(r.pkg, r.slot) }
                    }
                }
            }
        }
        if (live.running.isNotEmpty()) item {
            PrimaryButton("Tümünü Durdur", Modifier.fillMaxWidth().padding(16.dp)) { vm.killAll() }
        }
    }
}
