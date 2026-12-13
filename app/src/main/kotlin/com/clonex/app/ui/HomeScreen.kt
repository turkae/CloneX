package com.clonex.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.clonex.app.MainViewModel
import com.clonex.app.data.CloneEntity
import com.clonex.app.theme.C
import com.clonex.app.util.Camouflage
import com.clonex.app.util.IconStore
import com.clonex.app.util.LockAuth
import com.clonex.engine.VirtualCore

@Composable
fun CloneIcon(e: CloneEntity, size: Int = 56) {
    val ctx = LocalContext.current
    val bmp = remember(e.pkg, e.camouflage) { IconStore.get(ctx, e.pkg, e.camouflage).asImageBitmap() }
    Image(bmp, null, Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.22f).dp)))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(vm: MainViewModel, onAdd: () -> Unit) {
    val activity = LocalContext.current as FragmentActivity
    val clones by vm.clones.collectAsStateCompat()
    val live by vm.live.collectAsStateCompat()
    var menu by remember { mutableStateOf<CloneEntity?>(null) }
    val running = live.running.map { it.pkg to it.slot }.toSet()

    // Dokununca anında görsel geri bildirim: klon süreci açılana kadar (soğuk açılış birkaç sn sürebilir) kart "Açılıyor…" gösterir.
    val launching = remember { mutableStateMapOf<String, Long>() }
    val runningNow by rememberUpdatedState(running)
    LaunchedEffect(launching.isNotEmpty()) {
        while (launching.isNotEmpty()) {
            kotlinx.coroutines.delay(300)
            val now = System.currentTimeMillis()
            launching.entries.toList().forEach { (k, t) ->
                val up = runningNow.any { "${it.first}#${it.second}" == k }
                if ((up && now - t > 1800) || now - t > 15_000) launching.remove(k)
            }
        }
    }

    fun open(e: CloneEntity) {
        val key = "${e.pkg}#${e.slot}"
        if (key in launching) return
        fun go() { launching[key] = System.currentTimeMillis(); vm.launch(activity, e) }
        if (e.locked) LockAuth.authenticate(activity, vm.prefs, "${Camouflage.label(e.name, e.camouflage)} kilitli", { go() })
        else go()
    }

    Column(Modifier.fillMaxSize()) {
        TitleRow("Sanal Alan") { Badge("${clones.size} klon · ${live.running.size} çalışıyor") }
        if (clones.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Text("Henüz klon yok", color = C.Text, style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
                Text("Uygulamaları klonlayıp birbirinden tamamen bağımsız hesaplarla kullanın. Reklam yok, izleyici yok.",
                    color = C.Muted, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 12.dp))
                PrimaryButton("Uygulama Ekle", onClick = onAdd)
            }
        } else LazyVerticalGrid(
            GridCells.Adaptive(96.dp), Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(clones, key = { "${it.pkg}#${it.slot}" }) { e ->
                val isRunning = (e.pkg to e.slot) in running
                val isLaunching = "${e.pkg}#${e.slot}" in launching
                val src = remember { MutableInteractionSource() }
                Column(
                    Modifier.fillMaxWidth().pressScale(src).clip(RoundedCornerShape(18.dp)).background(C.Card)
                        .combinedClickable(interactionSource = src, indication = LocalIndication.current, onClick = { open(e) }, onLongClick = { menu = e })
                        .padding(vertical = 14.dp, horizontal = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val a by animateFloatAsState(if (isLaunching) 0.45f else 1f, label = "launchAlpha")
                        Box(Modifier.graphicsLayer { alpha = a }) { CloneIcon(e) }
                        if (isLaunching) CircularProgressIndicator(Modifier.size(30.dp), color = C.Emerald, strokeWidth = 3.dp)
                        if (e.locked) Icon(Icons.Default.Lock, null, tint = C.Cyan, modifier = Modifier.align(Alignment.BottomEnd).size(16.dp).background(C.Bg, RoundedCornerShape(50)).padding(2.dp))
                    }
                    OneLine(Camouflage.label(e.name, e.camouflage), color = C.Text, size = 13, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp))
                    if (isLaunching) OneLine("Açılıyor…", color = C.Cyan, size = 11)
                    else if (isRunning) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { Dot(C.Emerald); OneLine("Çalışıyor", color = C.Emerald, size = 11) }
                    else OneLine("Hazır", color = C.Muted, size = 11)
                }
            }
        }
    }
    menu?.let { CloneMenu(vm, it, activity, onDismiss = { menu = null }, onOpen = { open(it) }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CloneMenu(vm: MainViewModel, e: CloneEntity, activity: FragmentActivity, onDismiss: () -> Unit, onOpen: () -> Unit) {
    var dialog by remember { mutableStateOf("") }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u: Uri? -> if (u != null) vm.backup(e, u) }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) vm.restore(e, u) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun item(label: String, danger: Boolean = false, action: () -> Unit): @Composable () -> Unit = {
        OneLine(label, color = if (danger) C.Danger else C.Text, size = 16, modifier = Modifier.fillMaxWidth()
            .clickable { action() }.padding(horizontal = 24.dp, vertical = 14.dp))
    }

    if (dialog.isEmpty()) ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = C.Card) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                CloneIcon(e, 44)
                Column { OneLine(e.name, color = C.Text, size = 18); OneLine(e.pkg, color = C.Muted, size = 12) }
            }
            HorizontalDivider(color = C.Outline)
            item("Başlat") { onDismiss(); onOpen() }()
            item("Ana Ekrana Kısayol Ekle") { vm.pinShortcut(e); onDismiss() }()
            item("Gizlilik / Kimlik Ayarları") { dialog = "privacy" }()
            item("Ad ve Kamuflaj") { dialog = "camo" }()
            item(if (e.locked) "Klon Kilidini Kaldır" else "Klonu Kilitle (PIN / Biyometrik)") {
                if (!vm.prefs.hasPin && !e.locked) { vm.messages.tryEmit("Önce Ayarlar'dan PIN belirleyin") }
                else LockAuth.authenticate(activity, vm.prefs, "Doğrula", { vm.setLocked(e, !e.locked) })
                onDismiss()
            }()
            item("Zorla Durdur") { vm.forceStop(e); onDismiss() }()
            item("Önbelleği Temizle") { vm.clearCache(e); onDismiss() }()
            item("Klon Verisini Yedekle (ZIP)") { backupLauncher.launch("${e.name.replace(Regex("[^A-Za-z0-9ÇçĞğİıÖöŞşÜü_#-]"), "_")}.zip") }()
            item("Yedekten Geri Yükle") { restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }()
            item("Verileri Sıfırla", danger = true) { dialog = "reset" }()
            item("Klonu Sil", danger = true) { dialog = "delete" }()
        }
    }
    when (dialog) {
        "privacy" -> PrivacyDialog(e, vm.settingsOf(e), { vm.saveSettings(e, it) }, onDismiss)
        "camo" -> CamouflageDialog(e, { n, k -> vm.rename(e, n, k) }, onDismiss)
        "reset" -> ConfirmDialog("Veriler sıfırlansın mı?", "${e.name} içindeki tüm oturum ve veriler silinir. Bu işlem geri alınamaz.", "Sıfırla", true, { vm.resetData(e) }, onDismiss)
        "delete" -> ConfirmDialog("Klon silinsin mi?", "${e.name} ve tüm verileri kalıcı olarak silinir.", "Sil", true, { vm.delete(e) }, onDismiss)
    }
}
