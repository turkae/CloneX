package com.clonex.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.clonex.app.MainViewModel
import com.clonex.app.data.Category
import com.clonex.app.theme.C
import com.clonex.app.util.IconStore

@Composable
fun AddScreen(vm: MainViewModel, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val clones by vm.clones.collectAsStateCompat()
    var query by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf(Category.ALL) }
    var system by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(system) { vm.loadApps(system) }

    val list = vm.apps.filter {
        (cat == Category.ALL || it.category == cat) && (query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true))
    }

    Column(Modifier.fillMaxSize()) {
        TitleRow("Uygulama Ekle")
        OutlinedTextField(
            query, { query = it }, singleLine = true, placeholder = { Text("Uygulama ara…") },
            leadingIcon = { Icon(Icons.Default.Search, null) }, shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Category.values().toList()) { c ->
                FilterChip(
                    cat == c, { cat = c }, label = { OneLine(c.title, size = 13) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = C.Emerald, selectedLabelColor = C.Bg, containerColor = C.Card, labelColor = C.Text),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            OneLine("Sistem uygulamalarını göster", color = C.Muted, size = 13)
            Switch(system, { system = it }, colors = SwitchDefaults.colors(checkedTrackColor = C.Emerald, checkedThumbColor = C.Bg))
        }
        if (vm.appsLoading && vm.apps.isEmpty()) Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) { CircularProgressIndicator(color = C.Emerald) }
        else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.pkg }) { a ->
                val n = clones.count { it.pkg == a.pkg }
                val on = a.pkg in selected
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (on) C.CardHi else C.Card)
                        .clickable { selected = if (on) selected - a.pkg else selected + a.pkg }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val bmp = remember(a.pkg) { IconStore.get(ctx, a.pkg).asImageBitmap() }
                    Image(bmp, null, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)))
                    Column(Modifier.weight(1f)) {
                        OneLine(a.label, color = C.Text, size = 15)
                        OneLine("${a.pkg} · ${MainViewModel.fmt(a.sizeBytes)}", color = C.Muted, size = 11)
                    }
                    if (n > 0) Badge("$n klon", C.Cyan)
                    Checkbox(on, { selected = if (on) selected - a.pkg else selected + a.pkg }, colors = CheckboxDefaults.colors(checkedColor = C.Emerald, checkmarkColor = C.Bg))
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(C.Bg).padding(16.dp)) {
            PrimaryButton(
                if (selected.isEmpty()) "Klonlamak için uygulama seçin" else "Seçilenleri Klonla (${selected.size})",
                Modifier.fillMaxWidth(), enabled = selected.isNotEmpty() && vm.busy == null,
            ) { vm.addClones(selected.toList()) { selected = emptySet(); onDone() } }
        }
    }
}
