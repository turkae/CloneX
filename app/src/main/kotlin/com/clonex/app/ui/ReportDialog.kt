package com.clonex.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clonex.app.theme.C

/** Sanal süreçte (:v0..:v7) oluşan hatayı gösterir; sessiz "0/8" durumunu bitirir. */
@Composable
fun StartReportDialog(text: String, onDismiss: () -> Unit) {
    val clip = LocalClipboardManager.current
    // Rapor ilk satırında başlığını taşır ("Klon Çökme Tanılama Raporu" / "Klon Başlatma Tanılama Raporu").
    val first = text.lineSequence().firstOrNull().orEmpty()
    val title = if (first.startsWith("Klon ") && first.endsWith("Raporu")) first else "Klon Başlatma Tanılama Raporu"
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = C.Card, titleContentColor = C.Text, textContentColor = C.Muted,
        title = { Text(title) },
        text = {
            Text(
                text, color = C.Muted, fontSize = 11.sp, lineHeight = 14.sp,
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton({ clip.setText(AnnotatedString(text)) }) { OneLine("Kopyala", color = C.Emerald) } },
        dismissButton = { TextButton(onDismiss) { OneLine("Kapat", color = C.Muted) } },
    )
}
