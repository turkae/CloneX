package com.clonex.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.clonex.app.data.CloneEntity
import com.clonex.app.theme.C
import com.clonex.app.util.Camouflage
import com.clonex.engine.core.CloneSettings

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, danger: Boolean = true, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Card, titleContentColor = C.Text, textContentColor = C.Muted,
        title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton({ onConfirm(); onDismiss() }) { OneLine(confirm, color = if (danger) C.Danger else C.Emerald) } },
        dismissButton = { TextButton(onDismiss) { OneLine("Vazgeç", color = C.Muted) } },
    )
}

@Composable
private fun SwitchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = C.Text)
            if (sub != null) Text(sub, color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = C.Emerald, checkedThumbColor = C.Bg))
    }
}

/** Kamuflaj & ad: klon adi ve gorunen simge/ad (kasa + ana ekran kisayolu). */
@Composable
fun CamouflageDialog(e: CloneEntity, onSave: (name: String, camouflage: String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(e.name) }
    var key by remember { mutableStateOf(e.camouflage) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Card, titleContentColor = C.Text,
        title = { Text("Ad ve Kamuflaj") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Klon adı") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Görünüm", color = C.Muted)
                val options = listOf("" to "Kapalı (gerçek ad ve simge)") + Camouflage.presets.map { it.key to it.label }
                options.forEach { (k, label) ->
                    Row(Modifier.fillMaxWidth().clickable { key = k }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(key == k, { key = k })
                        Text(label, color = C.Text)
                    }
                }
            }
        },
        confirmButton = { TextButton({ onSave(name.trim(), key); onDismiss() }) { OneLine("Kaydet", color = C.Emerald) } },
        dismissButton = { TextButton(onDismiss) { OneLine("Vazgeç", color = C.Muted) } },
    )
}

private data class DeviceProfile(val title: String, val brand: String, val manufacturer: String, val model: String, val device: String)

private val profiles = listOf(
    DeviceProfile("Samsung Galaxy S23", "samsung", "samsung", "SM-S911B", "dm1q"),
    DeviceProfile("Google Pixel 8", "google", "Google", "Pixel 8", "shiba"),
    DeviceProfile("Xiaomi 13", "Xiaomi", "Xiaomi", "2211133G", "fuxi"),
    DeviceProfile("OnePlus 11", "OnePlus", "OnePlus", "CPH2449", "salami"),
)

/** Klon bazli gizlilik / kimlik kalkani: ANDROID_ID, cihaz profili, bildirim kontrolu. */
@Composable
fun PrivacyDialog(e: CloneEntity, initial: CloneSettings, onSave: (CloneSettings) -> Unit, onDismiss: () -> Unit) {
    var s by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Card, titleContentColor = C.Text,
        title = { Text("Gizlilik · ${e.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SwitchRow("Sahte ANDROID_ID", "Hesap ilişkilendirme ve cihaz banlarına karşı bu klona özel kimlik", s.spoofAndroidId) {
                    s = s.copy(spoofAndroidId = it, androidId = if (it && s.androidId.isBlank()) CloneSettings.randomAndroidId() else s.androidId)
                }
                if (s.spoofAndroidId) {
                    OutlinedTextField(
                        s.androidId, { v -> s = s.copy(androidId = v.filter { c -> c.isLetterOrDigit() }.take(16).lowercase()) },
                        label = { Text("ANDROID_ID (16 hex)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    )
                    TextButton({ s = s.copy(androidId = CloneSettings.randomAndroidId()) }) { OneLine("Yeni rastgele kimlik üret", color = C.Cyan) }
                }
                SwitchRow("Cihaz marka/model gizleme", "Klon farklı bir cihaz profili görür", s.spoofDevice) { s = s.copy(spoofDevice = it) }
                if (s.spoofDevice) profiles.forEach { p ->
                    val sel = s.deviceModel == p.model
                    Row(Modifier.fillMaxWidth().clickable {
                        s = s.copy(deviceBrand = p.brand, deviceManufacturer = p.manufacturer, deviceModel = p.model, deviceName = p.device)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(sel, { s = s.copy(deviceBrand = p.brand, deviceManufacturer = p.manufacturer, deviceModel = p.model, deviceName = p.device) })
                        Text(p.title, color = C.Text)
                    }
                }
                Text("Bildirimler", color = C.Muted, modifier = Modifier.padding(top = 6.dp))
                listOf(
                    CloneSettings.NotificationMode.SHOW to "Göster",
                    CloneSettings.NotificationMode.SILENT to "Sessize al",
                    CloneSettings.NotificationMode.HIDE to "Gizle (hiç gösterme)",
                ).forEach { (m, label) ->
                    Row(Modifier.fillMaxWidth().clickable { s = s.copy(notificationMode = m) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(s.notificationMode == m, { s = s.copy(notificationMode = m) })
                        Text(label, color = C.Text)
                    }
                }
            }
        },
        confirmButton = { TextButton({ onSave(s); onDismiss() }) { OneLine("Kaydet", color = C.Emerald) } },
        dismissButton = { TextButton(onDismiss) { OneLine("Vazgeç", color = C.Muted) } },
    )
}

/** PIN belirleme (en az 4 hane, tekrar ile). */
@Composable
fun SetPinDialog(onSet: (String) -> Unit, onDismiss: () -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val ok = a.length >= 4 && a == b
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Card, titleContentColor = C.Text,
        title = { Text("PIN belirle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val kb = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                OutlinedTextField(a, { a = it.filter(Char::isDigit).take(12) }, label = { Text("PIN (en az 4 hane)") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = kb)
                OutlinedTextField(b, { b = it.filter(Char::isDigit).take(12) }, label = { Text("PIN tekrar") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = kb, isError = b.isNotEmpty() && a != b)
            }
        },
        confirmButton = { TextButton({ onSet(a); onDismiss() }, enabled = ok) { OneLine("Kaydet", color = if (ok) C.Emerald else C.Muted) } },
        dismissButton = { TextButton(onDismiss) { OneLine("Vazgeç", color = C.Muted) } },
    )
}
