package com.clonex.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.clonex.app.theme.C

/** Basılınca yayla küçülüp bırakınca geri gelen dokunma geri bildirimi (yalnızca graphicsLayer; yerleşimi etkilemez, ucuz). */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource, pressed: Float = 0.94f): Modifier {
    val isPressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (isPressed) pressed else 1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium), label = "press")
    return this.graphicsLayer { scaleX = s; scaleY = s }
}

/** Tek satir, tasmayan metin (butonlar ve basliklar icin). */
@Composable
fun OneLine(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, size: Int = 14, weight: FontWeight? = null) {
    Text(text, modifier, color = color, fontSize = size.sp, fontWeight = weight, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Button(
        onClick, modifier.pressScale(src, 0.96f), enabled = enabled, interactionSource = src, shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = C.Emerald, contentColor = Color(0xFF04110C), disabledContainerColor = C.CardHi, disabledContentColor = C.Muted),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) { OneLine(text, weight = FontWeight.SemiBold) }
}

@Composable
fun GhostButton(text: String, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) {
    val c = if (danger) C.Danger else C.Cyan
    val src = remember { MutableInteractionSource() }
    OutlinedButton(
        onClick, modifier.pressScale(src, 0.96f), interactionSource = src, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, c.copy(alpha = 0.5f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = c), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
    ) { OneLine(text, size = 13) }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().background(C.Card, RoundedCornerShape(18.dp)).padding(16.dp)) { content() }
}

@Composable
fun Badge(text: String, color: Color = C.Emerald) {
    Box(Modifier.background(color.copy(alpha = 0.16f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp)) {
        OneLine(text, color = color, size = 11, weight = FontWeight.Medium)
    }
}

@Composable
fun TitleRow(title: String, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        OneLine(title, color = C.Text, size = 24, weight = FontWeight.Bold, modifier = Modifier.weight(1f, fill = false))
        Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
    }
}

@Composable
fun Dot(color: Color) { Box(Modifier.size(8.dp).background(color, RoundedCornerShape(50))) }

@Composable
fun Labeled(label: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        OneLine(label, color = C.Muted, size = 12)
        content()
    }
}
