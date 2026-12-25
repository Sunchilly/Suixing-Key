package com.changan.carctrl.ui.feature.control

import com.changan.carctrl.ui.*
import com.changan.carctrl.ui.feature.status.*
import com.changan.carctrl.ui.feature.photo.*
import com.changan.carctrl.ui.feature.trace.*
import com.changan.carctrl.ui.feature.maint.*
import com.changan.carctrl.ui.feature.mine.*

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

internal data class Cmd(val cmd: String, val label: String, val warn: Boolean = false)

internal val commands = listOf(
    Cmd("UnLockDoor", "解锁"), Cmd("LockDoor", "闭锁"),
    Cmd("OpenWindow", "开车窗"), Cmd("CloseWindow", "关车窗"), Cmd("WindowSlit", "车窗留缝"),
    Cmd("OpenTrunk", "开尾门", true), Cmd("CloseTrunk", "关尾门"),
    Cmd("OpenEngine", "远程启动", true), Cmd("CloseEngine", "远程熄火", true),
    Cmd("RemoteSearchCar", "寻车"), Cmd("FlashLight", "闪灯"), Cmd("Whistle", "鸣笛", true),
    Cmd("OpenAir", "开空调"), Cmd("CloseAir", "关空调")
)

/** 蓝牙直连协议只认这 7 条，其余能力必须走云端，别在近场模式下摆一排按不动的按钮 */
internal val bleCapable = setOf(
    "UnLockDoor", "LockDoor", "OpenWindow", "CloseWindow",
    "RemoteSearchCar", "OpenTrunk", "CloseTrunk"
)

@Composable
fun ControlPage(
    mode: String,
    onSwitchMode: () -> Unit = {},
    onOpenLogin: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf("") }
    var macPicker by remember { mutableStateOf(false) }

    // 与车/云端相关的状态在 ViewModel；正在下发的按钮高亮是纯交互态，留在本地
    val vm = remember {
        androidx.lifecycle.ViewModelProvider(ctx as androidx.activity.ComponentActivity)
            .get(ControlViewModel::class.java)
    }
    val ui by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.start(ctx) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SxCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (mode == "ble") "近场控车" else "远程控车",
                    fontSize = 10.5.sp, letterSpacing = 1.6.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                ChannelPill(mode, onSwitchMode)
            }
            Spacer(Modifier.height(14.dp))
            val shown = if (mode == "ble") commands.filter { it.cmd in bleCapable } else commands
            shown.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { c ->
                        CmdButton(c, busy == c.cmd, Modifier.weight(1f)) {
                            busy = c.cmd
                            scope.launch {
                                val r = CarApi.control(ctx, c.cmd)
                                busy = ""
                                val ok = r.optBoolean("ok", false)
                                toast(ctx, if (ok) "${c.label}已下发" else "${c.label}失败：" +
                                    jstr(r, "msg", "error").ifEmpty { "车辆未响应" })
                            }
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        SxCard {
            SxSectionTitle("控车码", if (SxPrefs.pin(ctx).isEmpty()) "未设置" else "已设置")
            Spacer(Modifier.height(10.dp))
            var pinDlg by remember { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().clickable { pinDlg = true }.padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("修改控车码", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    if (SxPrefs.pin(ctx).isEmpty()) "点此设置  ›" else "••••（已设置）  ›",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
            Text("与引力域 App 里设置的 4~6 位数字一致，云端控车会随指令校验", fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (pinDlg) {
                var txt by remember { mutableStateOf("") }
                var busyPin by remember { mutableStateOf(false) }
                AlertDialog(
                    onDismissRequest = { pinDlg = false },
                    title = { Text("设置控车码") },
                    text = {
                        Column {
                            OutlinedTextField(
                                value = txt, onValueChange = { txt = it.filter { c -> c.isDigit() }.take(6) },
                                singleLine = true, label = { Text("4~6 位数字") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text("同时会写入本机并同步到云端（setPin）", fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = !busyPin, onClick = {
                            if (txt.length < 4) { toast(ctx, "控车码至少 4 位") } else {
                                busyPin = true
                                scope.launch {
                                    SxPrefs.setPin(ctx, txt)
                                    val r = CarApi.setPin(ctx, txt)
                                    busyPin = false
                                    pinDlg = false
                                    toast(ctx, if (r.optBoolean("ok", true)) "控车码已设置" else
                                        "已存本机，云端返回：" + jstr(r, "msg", "error").ifEmpty { "未知" })
                                }
                            }
                        }) { Text("保存") }
                    },
                    dismissButton = { TextButton(onClick = { pinDlg = false }) { Text("取消") } }
                )
            }
        }

        SxCard {
            SxSectionTitle("远程拍照")
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CmdButton(Cmd("photograph", "车外拍照"), busy == "photograph", Modifier.weight(1f)) {
                    busy = "photograph"
                    scope.launch {
                        val r = CarApi.controlSoft(ctx, "photograph")
                        busy = ""
                        toast(ctx, if (r.optBoolean("ok", false)) "拍照指令已下发，稍后进相册查看"
                        else "失败：" + jstr(r, "msg", "error"))
                    }
                }
                CmdButton(Cmd("InCarPhoto", "车内拍照"), busy == "InCarPhoto", Modifier.weight(1f)) {
                    busy = "InCarPhoto"
                    scope.launch {
                        val r = CarApi.controlSoft(ctx, "InCarPhoto")
                        busy = ""
                        toast(ctx, if (r.optBoolean("ok", false)) jstr(r, "msg").ifEmpty { "车内拍照已下发" }
                        else "失败：" + jstr(r, "msg", "error"))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            var albumOpen by remember { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(SxTokens.radiusSmall))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .clickable { albumOpen = true }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("远程照片", Modifier.weight(1f), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text("车外 / 车内 · 按日期  ›", fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (albumOpen) PhotoAlbum(ctx) { albumOpen = false }
        }

        SxCard {
            SxSectionTitle("蓝牙数字钥匙", if (ui.bleOn) "已开通" else "未开通")
            Spacer(Modifier.height(10.dp))
            BleStatusBar(onBind = { macPicker = true })
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(SxTokens.radiusSmall))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .clickable { macPicker = true }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("车机蓝牙地址", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        if (ui.macBound.isEmpty()) "未绑定 · 点此自动搜索附近车机"
                        else "已绑定车机地址 · 点按可改",
                        fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text("选择 ›", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            Text(ui.bleText, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            SxWideButton(if (ui.bleOn) "更新蓝牙钥匙" else "下载蓝牙钥匙") {
                scope.launch {
                    toast(ctx, "正在申请车钥匙，可能需要 1~2 分钟…")
                    val r = CarApi.bleProvision(ctx)
                    val ok = r.optBoolean("ok", false)
                    val needLogin = r.optBoolean("needWylLogin", false)
                    toast(ctx, if (ok) "钥匙已就绪" else "开通失败：" + jstr(r, "msg", "error").ifEmpty { "云端未签发" })
                    if (ok) {
                        vm.markProvisioned()
                    } else if (needLogin) {
                        // 本地没有任何登录凭据时才回登录页；账号态已登录一律直接用
                        onOpenLogin()
                    }
                }
            }
            if (macPicker) MacPicker(ctx, ui.macBound) { picked ->
                macPicker = false
                scope.launch {
                    if (picked != null) {
                        val r = CarApi.bleBindMac(ctx, picked)
                        val ok = r.optBoolean("ok", false)
                        toast(ctx, jstr(r, "msg", "error").ifEmpty { if (ok) "已绑定" else "绑定失败" })
                    }
                    // 绑定 / 清除 / 取消 之后都重新读一次真实状态，避免界面停在旧地址上
                    vm.refreshMac(ctx)
                }
            }
        }

        SxCard {
            SxSectionTitle("无感控车")
            Spacer(Modifier.height(6.dp))
            SwitchRow("近车自动解锁", ui.autoUnlock) { v ->
                scope.launch {
                    if (!vm.setAutoUnlock(ctx, v)) toast(ctx, "设置失败：云端未确认")
                    if (v && !CarApi.powerStatus(ctx).optBoolean("ignored", false)) {
                        CarApi.powerRequest(ctx)
                        toast(ctx, "感应要在后台常驻，请在弹窗里允许本应用忽略电池优化")
                    }
                }
            }
            SwitchRow("离车自动上锁", ui.autoLock) { v ->
                scope.launch {
                    if (!vm.setAutoLock(ctx, v)) toast(ctx, "设置失败：云端未确认")
                    if (v && !CarApi.powerStatus(ctx).optBoolean("ignored", false)) {
                        CarApi.powerRequest(ctx)
                        toast(ctx, "感应要在后台常驻，请在弹窗里允许本应用忽略电池优化")
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            var powerOk by remember { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(Unit) {
                powerOk = CarApi.powerStatus(ctx).optBoolean("ignored", false)
            }
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(SxTokens.radiusSmall))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .clickable {
                        scope.launch {
                            if (powerOk == true) {
                                CarApi.openAutoStart(ctx)
                            } else {
                                CarApi.powerRequest(ctx)
                                kotlinx.coroutines.delay(800)
                                powerOk = CarApi.powerStatus(ctx).optBoolean("ignored", false)
                            }
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("后台保活", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        when (powerOk) {
                            true -> "已加白 · 点此为「自启动」授权"
                            false -> "未加白 · 点此允许后台运行"
                            else -> "检查中…"
                        },
                        fontSize = 10.5.sp,
                        color = if (powerOk == false) Color(0xFFB3121C)
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    if (powerOk == true) "自启动 ›" else "去设置 ›",
                    fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (mode == "ble") "当前走蓝牙直连（车内近场更稳）" else "当前走云端网关（远程也可下发）",
                fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

/* ============================ 蓝牙连接状态栏 ============================ */

/**
 * 蓝牙链路状态栏：常驻控车页顶部，直接回答「连上没 / 信号多强 / 车在不在附近」。
 * 每 2 秒读一次本机状态（纯内存读取，不发网络），点一下立即刷新。
 * 亮点：广播在场与建链状态分开表达 —— 车机广播地址多为未解析占位地址，
 * 能证明车在附近但连不上，必须用绑定过的真实地址直连。
 */

