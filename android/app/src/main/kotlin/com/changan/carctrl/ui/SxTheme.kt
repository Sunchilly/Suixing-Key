package com.changan.carctrl.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 设计令牌：与 docs/设计与规范.md 一致（卡片 22 / 内层 15 / 主视觉 24 / 小件 12 / 微件 8） */
object SxTokens {
    val radiusCard = 22.dp
    val radiusInner = 15.dp
    val radiusHero = 24.dp
    val radiusSmall = 12.dp
    val radiusMicro = 8.dp

    val brand = Color(0xFF0A84FF)
    val brandDark = Color(0xFF4DA3FF)
    val statusAccent = Color(0xFFF2663D)
    val ok = Color(0xFF1FA855)
    val charge = Color(0xFF17B26A)          // 充电中
    val warn = Color(0xFFE0A100)            // 提醒/风险
    val bleAccent = Color(0xFF0FA9C9)       // 蓝牙通道
    val bleAccentSoft = Color(0x1F0FA9C9)
    val idleDot = Color(0xFF9AA3AF)          // 中性灰点：未连接/未就绪
    val scrim = Color(0x66000000)           // 图片/浮层遮罩
    val glassFillDark = Color(0x33FFFFFF)   // 车模悬浮胶囊（深色主题）
    val glassFillLight = Color(0x2E0B0E14)
    val glassLabelDark = Color(0xFFF2F5F9)
    val glassLabelLight = Color(0xFF14181F)
    val glassSubDark = Color(0xB3F2F5F9)
    val glassSubLight = Color(0x99141F32)

    val lightBg = Color(0xFFF2F4F8)
    val lightSurface = Color(0xFFFFFFFF)
    val lightLabel = Color(0xFF14181F)
    val lightLabel2 = Color(0xFF495260)
    val lightSep = Color(0x17141E32)

    val darkBg = Color(0xFF0B0E14)
    val darkSurface = Color(0xFF161B25)
    val darkLabel = Color(0xFFF5F7FA)
    val darkLabel2 = Color(0xFFAEB8C7)
    val darkSep = Color(0x13FFFFFF)
}

private val LightScheme = lightColorScheme(
    primary = SxTokens.brand,
    onPrimary = Color.White,
    background = SxTokens.lightBg,
    onBackground = SxTokens.lightLabel,
    surface = SxTokens.lightSurface,
    onSurface = SxTokens.lightLabel,
    surfaceVariant = Color(0xFFEEF1F6),
    onSurfaceVariant = SxTokens.lightLabel2,
    outlineVariant = SxTokens.lightSep
)

private val DarkScheme = darkColorScheme(
    primary = SxTokens.brandDark,
    onPrimary = Color(0xFF06121F),
    background = SxTokens.darkBg,
    onBackground = SxTokens.darkLabel,
    surface = SxTokens.darkSurface,
    onSurface = SxTokens.darkLabel,
    surfaceVariant = Color(0xFF1D2430),
    onSurfaceVariant = SxTokens.darkLabel2,
    outlineVariant = SxTokens.darkSep
)

@Composable
fun SxTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, content = content)
}

@Composable
fun SxCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(SxTokens.radiusCard))
            .background(MaterialTheme.colorScheme.surface)
            .padding(18.dp),
        content = content
    )
}

@Composable
fun SxSectionTitle(text: String, trailing: String = "") {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            text, fontSize = 10.5.sp, letterSpacing = 1.6.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (trailing.isNotEmpty()) {
            Text(trailing, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun SxMetric(label: String, value: String, modifier: Modifier = Modifier, accent: Color? = null) {
    Column(modifier) {
        Text(label, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            color = accent ?: MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun SxVital(label: String, value: String, modifier: Modifier = Modifier, warn: Boolean = false) {
    Column(
        modifier
            .clip(RoundedCornerShape(SxTokens.radiusSmall))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(
            value, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            color = if (warn) SxTokens.statusAccent else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun SxChip(text: String, selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(SxTokens.radiusSmall))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text, fontSize = 12.sp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

/** 整行按钮：卡片底部的主操作（下载钥匙、开通这类），避免和状态文案挤在一行 */
@Composable
fun SxWideButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(SxTokens.radiusSmall))
            .background(
                MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 0.12f else 0.05f)
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = if (enabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

fun toast(ctx: Context, msg: String) {
    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}

fun jstr(json: org.json.JSONObject?, vararg keys: String): String {
    if (json == null) return ""
    for (k in keys) {
        if (!json.has(k) || json.isNull(k)) continue
        val s = json.optString(k, "").trim()
        if (s.isNotEmpty() && s != "null") return s
    }
    return ""
}

fun jnum(json: org.json.JSONObject?, vararg keys: String): Double? {
    if (json == null) return null
    for (k in keys) {
        if (!json.has(k) || json.isNull(k)) continue
        when (val v = json.opt(k)) {
            is Number -> return v.toDouble()
            is String -> v.trim().toDoubleOrNull()?.let { return it }
        }
    }
    return null
}
