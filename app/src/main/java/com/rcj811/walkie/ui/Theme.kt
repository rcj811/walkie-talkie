package com.rcj811.walkie.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/*
 * 設計規格（全 App 一致）
 * 風格：實體對講機——深炭灰機身、琥珀色液晶螢幕、發話時亮琥珀、收聽時亮綠。
 * 間距：4 的倍數（8 / 12 / 16 / 24）。圓角：卡片 14、按鈕 12、膠囊 50%。
 * 字級：標題 22 粗、區塊標 12 粗字距加寬、內文 16、輔助 13。
 */
object C {
    val bg = Color(0xFF121416)
    val surface = Color(0xFF1B1E22)
    val surfaceHi = Color(0xFF252A30)
    val line = Color(0xFF343A42)
    val text = Color(0xFFECE8E1)
    val muted = Color(0xFF8D949C)
    val amber = Color(0xFFFFB020)
    val amberDim = Color(0xFF5A4512)
    val lcd = Color(0xFF241E0E)
    val green = Color(0xFF4ADE80)
    val red = Color(0xFFF05252)
}

val Mono = FontFamily.Monospace

@Composable
fun WalkieTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.amber, onPrimary = C.bg,
            background = C.bg, onBackground = C.text,
            surface = C.surface, onSurface = C.text,
            surfaceVariant = C.surfaceHi, onSurfaceVariant = C.muted,
            outline = C.line, error = C.red,
        ),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.padding(top = 20.dp, bottom = 8.dp),
        style = TextStyle(color = C.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp),
    )
}

@Composable
fun Card(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val m = modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(14.dp))
        .background(C.surface)
        .border(1.dp, C.line, RoundedCornerShape(14.dp))
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(16.dp)
    Box(m) { content() }
}

@Composable
fun Avatar(name: String, photo: String?, size: Dp = 40.dp, ring: Color? = null) {
    val base = Modifier
        .size(size)
        .let { if (ring != null) it.border(2.dp, ring, CircleShape).padding(3.dp) else it }
        .clip(CircleShape)
        .background(C.surfaceHi)
    Box(base, contentAlignment = Alignment.Center) {
        Text(name.take(1), color = C.text, fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.Bold)
        if (!photo.isNullOrEmpty()) {
            AsyncImage(model = photo, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
        }
    }
}

@Composable
fun Pill(text: String, color: Color, filled: Boolean = false) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) color else Color.Transparent)
            .border(1.dp, color, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 3.dp)
    ) {
        Text(text, color = if (filled) C.bg else color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun ActionButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> C.surfaceHi
        danger -> Color.Transparent
        primary -> C.amber
        else -> C.surfaceHi
    }
    val fg = when {
        !enabled -> C.muted
        danger -> C.red
        primary -> C.bg
        else -> C.text
    }
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, if (danger) C.red else if (primary) C.amber else C.line, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

/** 琥珀色液晶顯示條（頻道名、代碼） */
@Composable
fun LcdBar(title: String, sub: String? = null, right: String? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(C.lcd)
            .border(1.dp, C.amberDim, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = C.amber, fontFamily = Mono, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (sub != null) Text(sub, color = C.amber.copy(alpha = 0.7f), fontFamily = Mono, fontSize = 12.sp)
        }
        if (right != null) {
            Spacer(Modifier.width(8.dp))
            Text(right, color = C.amber, fontFamily = Mono, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
        }
    }
}

@Composable
fun RowGap(content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}
