package com.changan.carctrl.ui.feature.control

import com.changan.carctrl.ui.*
import com.changan.carctrl.ui.feature.status.*
import com.changan.carctrl.ui.feature.photo.*
import com.changan.carctrl.ui.feature.trace.*
import com.changan.carctrl.ui.feature.maint.*
import com.changan.carctrl.ui.feature.mine.*

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun BleStatusBar(onBind: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var st by remember { mutableStateOf<JSONObject?>(null) }
    var tick by remember { mutableStateOf(0) }
    var binding by remember { mutableStateOf(false) }

    LaunchedEffect(tick) {
        while (true) {
            st = CarApi.bleStatus(ctx)
            kotlinx.coroutines.delay(2000)
        }
    }

    val s = st
    val ready = s?.optBoolean("sessionReady", false) ?: false
    val gatt = s?.optBoolean("gattConnected", false) ?: false
    val advNear = s?.optBoolean("advertNear", false) ?: false
    val advRssi = s?.optInt("advertRssi", 0) ?: 0
    val advDist = s?.optDouble("advertDistance", -1.0) ?: -1.0
    val linkRssi = s?.optInt("lastRssi", 0) ?: 0
    val mac = jstr(s, "vehicleMac")
    val macOk = s?.optBoolean("macIsVehicle", true) ?: true
    val err = jstr(s, "lastError")

    val dot = when {
        ready -> SxTokens.ok
        gatt -> SxTokens.bleAccent
        advNear -> SxTokens.warn
        !macOk -> SxTokens.statusAccent
        else -> SxTokens.idleDot
    }
    val title = when {
        ready -> "车机已连接"
        gatt -> "链路已建立 · 认证中"
        advNear -> "车在附近 · 未连接"
        !macOk -> "绑定的可能不是车机"
        s == null -> "读取蓝牙状态…"
        else -> "未连接车机"
    }
    val sub = when {
        ready -> (if (linkRssi != 0) "RSSI $linkRssi dBm · " else "") + "已通过数字钥匙认证，指令直连下发"
        gatt -> "正在与车机完成双向认证，稍等几秒"
        advNear -> "广播 ${advRssi}dBm" + (if (advDist >= 0) " · " + fmtBleDist(advDist) else "") +
            "，绑定真实地址后可直连"
        !macOk -> "绑定的地址不像车机，点下方「车机蓝牙地址」重新选或清除"
        mac.isNotEmpty() -> "已绑定车机地址 · 点右侧或点此刷新"
        err.isNotEmpty() -> err
        else -> "点此刷新，或到下方「车机蓝牙地址」绑定一次"
    }

    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(SxTokens.radiusSmall))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .clickable { tick++ }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface)
            Text(sub, fontSize = 10.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            if (binding) "连接中…" else if (ready) "已连" else "连接",
            fontSize = 11.5.sp, fontWeight = FontWeight.Medium,
            color = if (binding) MaterialTheme.colorScheme.onSurfaceVariant else SxTokens.bleAccent,
            modifier = Modifier.clickable(enabled = !binding) {
                binding = true
                scope.launch {
                    if (mac.isEmpty() || !macOk) onBind() else CarApi.bleAutoBind(ctx)
                    kotlinx.coroutines.delay(3500)
                    binding = false
                    tick++
                }
            }.padding(vertical = 4.dp, horizontal = 4.dp)
        )
    }
}

/** 蓝牙距离文案（与 BleScanner.describe 口径一致，本地轻量实现避免跨包依赖）。 */
internal fun fmtBleDist(m: Double): String = when {
    m < 0 -> "距离未知"
    m < 1.0 -> "1 米内"
    m < 10.0 -> String.format(java.util.Locale.CHINA, "约 %.1f 米", m)
    else -> "较远"
}

/* ============================ 远程照片 ============================ */

@Composable
internal fun CmdButton(c: Cmd, busy: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(SxTokens.radiusSmall))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .clickable(enabled = !busy) { onClick() }
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            c.label, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            color = if (busy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
        if (busy) Text("下发中…", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (c.warn) Text("需确认", fontSize = 9.sp, color = SxTokens.statusAccent)
    }
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/* ============================ 轨迹 ============================ */


