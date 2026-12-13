package com.clonex.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clonex.app.theme.C
import com.clonex.engine.diag.CrashReports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Ayarlar > Hata Raporları: tüm kayıtlı hata/uyarı raporları; kopyala, yenile, temizle. Ekranda kendiliğinden açılmaz. */
@Composable
fun ReportsScreen(onBack: () -> Unit) {
    val clip = LocalClipboardManager.current
    var text by remember { mutableStateOf("Yükleniyor…") }
    var tick by remember { mutableStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(tick) { text = withContext(Dispatchers.IO) { CrashReports.history() } }
    Column(Modifier.fillMaxSize()) {
        TitleRow("Hata Raporları")
        Column(Modifier.weight(1f).padding(16.dp, 0.dp, 16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton(if (copied) "Kopyalandı" else "Tümünü Kopyala", Modifier.weight(1f)) { clip.setText(AnnotatedString(text)); copied = true }
                GhostButton("Yenile", Modifier.weight(1f)) { tick++; copied = false }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("Temizle", Modifier.weight(1f), danger = true) {
                    CrashReports.clearHistory(); tick++; copied = false
                }
                GhostButton("Geri", Modifier.weight(1f)) { onBack() }
            }
            SelectionContainer(Modifier.weight(1f)) {
                Text(text, color = C.Muted, fontSize = 11.sp, lineHeight = 14.sp,
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()))
            }
        }
    }
}
