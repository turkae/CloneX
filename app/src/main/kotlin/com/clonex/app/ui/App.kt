package com.clonex.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.clonex.app.MainViewModel
import com.clonex.app.theme.C

private data class Tab(val title: String, val icon: ImageVector)

@Composable
fun CloneXApp(vm: MainViewModel) {
    val tabs = remember {
        listOf(Tab("Sanal Alan", Icons.Default.Home), Tab("Ekle", Icons.Default.Add), Tab("Görevler", Icons.Default.List), Tab("Ayarlar", Icons.Default.Settings))
    }
    var tab by remember { mutableIntStateOf(0) }
    // Ekle / Görevler / Ayarlar'dayken geri tuşu uygulamadan çıkmaz, Sanal Alan'a döner; Sanal Alan'da normal çıkış.
    BackHandler(enabled = tab != 0) { tab = 0 }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snack.showSnackbar(it) } }
    // Sanal süreçlerden gelen çökme/başlatma raporları (engine/diag): ~2 sn'de bir kontrol edilir.
    var report by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            // Raporlar artik ekranda acilmaz (dosyada saklanir); sessizce temizlenir.
            withContext(Dispatchers.IO) { com.clonex.engine.diag.CrashReports.dismissAll() }
            if (false && report == null) report = withContext(Dispatchers.IO) { com.clonex.engine.diag.CrashReports.latest()?.text }
            delay(2000)
        }
    }
    report?.let { r -> StartReportDialog(r) { report = null; com.clonex.engine.diag.CrashReports.dismissAll() } }

    Box(Modifier.fillMaxSize().background(C.Bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> HomeScreen(vm) { tab = 1 }
                    1 -> AddScreen(vm) { tab = 0 }
                    2 -> TasksScreen(vm)
                    else -> SettingsScreen(vm) {}
                }
            }
            NavigationBar(containerColor = C.Card) {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i },
                        icon = { Icon(t.icon, null) }, label = { OneLine(t.title, size = 11) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = C.Bg, selectedTextColor = C.Emerald, indicatorColor = C.Emerald,
                            unselectedIconColor = C.Muted, unselectedTextColor = C.Muted,
                        ),
                    )
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
        vm.busy?.let {
            Box(Modifier.fillMaxSize().background(Color(0xCC080B10)), Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = C.Emerald)
                    Text(it, color = C.Text, modifier = Modifier.padding(top = 16.dp))
                }
            }
        }
    }
}
