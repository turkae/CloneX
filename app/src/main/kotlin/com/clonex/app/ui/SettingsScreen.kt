package com.clonex.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.clonex.app.MainViewModel
import com.clonex.app.theme.C
import com.clonex.app.util.LockAuth
import com.clonex.engine.VirtualCore

@Composable
private fun ToggleRow(title: String, sub: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = C.Text)
            Text(sub, color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onChange, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = C.Emerald, checkedThumbColor = C.Bg))
    }
}

@Composable
fun SettingsScreen(vm: MainViewModel, onLockChanged: () -> Unit, onOpenReports: () -> Unit = {}) {
    val activity = LocalContext.current as FragmentActivity
    val prefs = vm.prefs
    var lockApp by remember { mutableStateOf(prefs.lockApp) }
    var bio by remember { mutableStateOf(prefs.useBiometric) }
    var hasPin by remember { mutableStateOf(prefs.hasPin) }
    var pinDialog by remember { mutableStateOf(false) }
    val bioAvailable = remember { LockAuth.biometricAvailable(activity) }
    val diag = remember { VirtualCore.diagnostics() }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        TitleRow("Güvenlik & Ayarlar")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    OneLine("Kasa Kilidi", color = C.Emerald, size = 13)
                    ToggleRow("Uygulama girişinde kilit", if (hasPin) "Açılışta PIN veya biyometrik doğrulama" else "Önce bir PIN belirleyin", lockApp, hasPin) {
                        prefs.lockApp = it; lockApp = it; onLockChanged()
                    }
                    ToggleRow("Parmak izi / yüz ile aç", if (bioAvailable) "androidx.biometric" else "Bu cihazda kayıtlı biyometri yok", bio && bioAvailable, bioAvailable) {
                        prefs.useBiometric = it; bio = it
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton(if (hasPin) "PIN Değiştir" else "PIN Belirle", Modifier.weight(1f)) { pinDialog = true }
                        if (hasPin) GhostButton("PIN'i Kaldır", Modifier.weight(1f), danger = true) {
                            prefs.clearPin(); hasPin = false; lockApp = false; onLockChanged()
                        }
                    }
                    Text("Seçili klonları kilitlemek için kasada klona uzun basıp “Klonu Kilitle”yi seçin.", color = C.Muted,
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            }
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OneLine("Hata Raporları", color = C.Emerald, size = 13)
                    Text("Uygulamadaki ve klonlardaki tüm hatalar burada toplanır; ekranda açılmaz. Açıp kopyalayıp gönderebilirsiniz.",
                        color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                    GhostButton("Hata Raporlarını Aç", Modifier.fillMaxWidth()) { onOpenReports() }
                }
            }
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OneLine("Yedekleme", color = C.Emerald, size = 13)
                    Text("Klon verisi, kasada klona uzun basıp “Klon Verisini Yedekle (ZIP)” ile dışa aktarılır; “Yedekten Geri Yükle” ile aynı uygulamaya geri alınır. Yedekleme öncesi klon durdurulur.",
                        color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            }
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OneLine("Motor Tanılama", color = C.Emerald, size = 13)
                    val ns = diag.nativeStats
                    listOf(
                        "Android SDK" to "${diag.sdk}", "ABI" to "${diag.abi} (${if (diag.is64) "64" else "32"} bit)",
                        "Gizli API" to if (diag.hiddenApiReady) "hazır" else "KAPALI",
                        "libvspace.so" to if (diag.nativeLoaded) "yüklü" else "yüklenemedi",
                        "Yönlendirme" to (ns?.let { "${it.redirects} çağrı · ${it.hookedSymbols} sembol · ${it.patchedSlots} slot" } ?: "ana süreçte pasif"),
                        "Klon / Çalışan" to "${diag.cloneCount} / ${diag.runningCount} (havuz ${diag.poolSize})",
                        "Süreç" to diag.processName,
                    ).forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            OneLine(k, color = C.Muted, size = 13); OneLine(v, color = C.Text, size = 13, modifier = Modifier.weight(1f, fill = false).padding(start = 12.dp))
                        }
                    }
                }
            }
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OneLine("Gizlilik Taahhüdü", color = C.Emerald, size = 13)
                    Text("Reklam yok. İzleyici yok. Analitik yok. Ağ erişimi yalnızca klonlanan uygulamaların kendi bağlantıları içindir.",
                        color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            }
        }
        Column(Modifier.padding(16.dp)) { PrimaryButton("Tüm Klonları Durdur", Modifier.fillMaxWidth()) { vm.killAll() } }
    }
    if (pinDialog) SetPinDialog({ prefs.setPin(it); hasPin = true; vm.messages.tryEmit("PIN kaydedildi") }, { pinDialog = false })
}
