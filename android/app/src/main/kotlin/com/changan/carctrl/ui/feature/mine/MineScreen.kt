package com.changan.carctrl.ui.feature.mine

import com.changan.carctrl.ui.*
import com.changan.carctrl.ui.feature.status.*
import com.changan.carctrl.ui.feature.control.*
import com.changan.carctrl.ui.feature.photo.*
import com.changan.carctrl.ui.feature.trace.*
import com.changan.carctrl.ui.feature.maint.*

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
import androidx.compose.runtime.collectAsState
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
fun MinePage(onOpenLogin: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm = remember {
        androidx.lifecycle.ViewModelProvider(ctx as androidx.activity.ComponentActivity)
            .get(MineViewModel::class.java)
    }
    val ui by vm.state.collectAsState()
    val info = ui.info
    val app = ui.app
    var model by remember { mutableStateOf(CarModels.selected(ctx)) }
    var paint by remember { mutableStateOf(SxPrefs.paint(ctx)) }
    var pickingPaint by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.start(ctx); vm.ensureUid(ctx) }

    val logged = info?.optBoolean("hasToken", false) == true

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SxCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (logged) "已登录" else "未登录", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                        color = if (logged) SxTokens.ok else SxTokens.statusAccent
                    )
                    Text(
                        if (logged) { val u = jstr(info, "uid"); val p = jstr(info, "phone"); when { u.isNotEmpty() -> "uid：" + u; p.isNotEmpty() -> "账号：" + p; else -> "账号已登录 · 云端未下发 ID" } }
                        else "登录后可读取车况、控车与钥匙",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SxChip(if (logged) "重新登录" else "登录") { onOpenLogin() }
            }
        }

        SxCard {
            SxSectionTitle("车型映射", "云端自动")
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(model.name, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                Text("${model.code} · ${model.powerLabel}", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            Text("车型由云端 VIN / 车型码自动识别，不需要手选", fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SxCard {
            SxSectionTitle("能量参数")
            Spacer(Modifier.height(10.dp))
            var tankDlg by remember { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().clickable { tankDlg = true }.padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("油箱容量", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    String.format(java.util.Locale.CHINA, "%.0f L  ›", SxPrefs.tank(ctx)),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
            Text("满油续航 = 当前续航 ÷ 油量百分比，油量百分比按这个容量换算", fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (tankDlg) {
                var txt by remember { mutableStateOf(String.format(java.util.Locale.CHINA, "%.0f", SxPrefs.tank(ctx))) }
                AlertDialog(
                    onDismissRequest = { tankDlg = false },
                    title = { Text("油箱容量") },
                    text = {
                        Column {
                            OutlinedTextField(
                                value = txt, onValueChange = { txt = it.filter { c -> c.isDigit() }.take(3) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                label = { Text("升（20~150）") }
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val v = txt.toFloatOrNull()
                            if (v == null || v < 20f || v > 150f) toast(ctx, "请输入 20~150 之间的数字")
                            else {
                                SxPrefs.setTank(ctx, v)
                                tankDlg = false
                                toast(ctx, "油箱容量已设为 ${v.toInt()} L")
                            }
                        }) { Text("保存") }
                    },
                    dismissButton = { TextButton(onClick = { tankDlg = false }) { Text("取消") } }
                )
            }
        }

        SxCard {
            SxSectionTitle("外观")
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clickable { pickingPaint = true }
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("车漆", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(SxPrefs.paintName(paint) + "  ›", fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("车牌", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    SxPrefs.plate(ctx).ifEmpty { "云端未下发" } + "  ·  自动",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        SxCard {
            SxSectionTitle("关于")
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("版本", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    jstr(app, "versionName").ifEmpty { "-" } + "（" + (jnum(app, "versionCode")?.toInt() ?: 0) + "）",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(10.dp))
            var checking by remember { mutableStateOf(false) }
            var pending by remember { mutableStateOf<SxUpdater.Info?>(null) }
            Row(
                Modifier.fillMaxWidth().clickable {
                    if (checking) return@clickable
                    checking = true
                    scope.launch {
                        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            SxUpdater.check(ctx)
                        }
                        checking = false
                        val info = r.info
                        when {
                            !r.ok -> toast(ctx, "检查失败：" + r.msg)
                            info != null && SxUpdater.isNewer(ctx, info) -> {
                                SxUpdater.markChecked(ctx, info.versionCode)
                                pending = info
                            }
                            else -> toast(ctx, "已是最新版本 " + SxUpdater.currentName(ctx))
                        }
                    }
                },
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("检查更新", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    if (checking) "检查中…" else "›",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            pending?.let { info ->
                SxUpdateDialog(
                    info = info,
                    currentCode = SxUpdater.currentCode(ctx),
                    onDismiss = { pending = null }
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clickable {
                    scope.launch {
                        CarApi.logout(ctx)
                        vm.reload(ctx)
                        toast(ctx, "已退出登录")
                    }
                },
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("退出登录", fontSize = 13.sp, color = SxTokens.statusAccent)
                Text("›", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(4.dp))
    }

    if (pickingPaint) {
        AlertDialog(
            onDismissRequest = { pickingPaint = false },
            title = { Text("选择车漆") },
            text = {
                Column {
                    SxPrefs.paints.forEach { (name, hex) ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    paint = hex
                                    SxPrefs.setPaint(ctx, hex)
                                    pickingPaint = false
                                    toast(ctx, "车漆：$name（车况页立即生效）")
                                }
                                .padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.size(18.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(Color(0xFF000000 or hex.toLong()))
                            )
                            Spacer(Modifier.size(12.dp))
                            Text(name, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            Spacer(Modifier.weight(1f))
                            if (paint == hex) Text("●", fontSize = 11.sp, color = SxTokens.brand)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickingPaint = false }) { Text("关闭") } }
        )
    }
}
/** 车机蓝牙地址：先自动搜一次（广播服务标识识别），搜不到再从系统配对表选或手填。 */
@Composable
internal fun MacPicker(ctx: Context, bound: String, onPick: (String?) -> Unit) {
    var list by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var scanned by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var cloudMacs by remember { mutableStateOf<List<String>>(emptyList()) }
    var manual by remember { mutableStateOf(bound) }
    var loading by remember { mutableStateOf(true) }
    var scanning by remember { mutableStateOf(false) }
    var scanNote by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    suspend fun doScan() {
        scanning = true
        scanNote = ""
        val r = CarApi.bleScanOnce(ctx)
        val arr = r.optJSONArray("devices")
        val out = mutableListOf<JSONObject>()
        if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        scanned = out.filter { it.optBoolean("vehicle", false) || it.optBoolean("connectable", false) }
        val vc = r.optInt("vehicleCount", 0)
        scanNote = when {
            !r.optBoolean("ok", false) -> jstr(r, "msg", "error").ifEmpty { "搜索失败" }
            scanned.isEmpty() -> "附近没搜到车机：车机可能已休眠（熄火一段时间后停发广播），或手机后台扫描被系统限制"
            vc == 0 -> "搜到 ${out.size} 台设备，但没有车机特征，可从下面选已配对设备或手填"
            else -> "搜到 $vc 个车机广播信号"
        }
        scanning = false
    }

    LaunchedEffect(Unit) {
        val r = CarApi.blePairedDevices(ctx)
        val arr = r.optJSONArray("devices")
        val out = mutableListOf<JSONObject>()
        if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        list = out
        loading = false
        doScan()
        // 云端车辆档案里若带车机 MAC，直接作为首选候选（免手填）
        val cp = CarApi.bleCloudProbe(ctx)
        val ma = cp.optJSONArray("macs")
        if (ma != null) {
            val cm = mutableListOf<String>()
            for (i in 0 until ma.length()) ma.optString(i).takeIf { it.isNotEmpty() }?.let { cm.add(it) }
            cloudMacs = cm
        }
    }
    AlertDialog(
        onDismissRequest = { onPick(null) },
        title = { Text("车机蓝牙地址", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "车机广播的是「未解析地址」，能证明车在附近但连不上；真正能连的地址要用下面搜到/绑定过的那个。",
                    fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))

                if (cloudMacs.isNotEmpty()) {
                    Text("云端档案地址", fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface)
                    cloudMacs.forEach { cm ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(SxTokens.radiusSmall))
                                .clickable { onPick(cm) }
                                .padding(vertical = 9.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(cm, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f))
                            Text("选用", fontSize = 10.5.sp, color = SxTokens.bleAccent)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("附近车机", fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    Text(if (scanning) "搜索中…" else "重新搜索", fontSize = 11.5.sp,
                        color = if (scanning) MaterialTheme.colorScheme.onSurfaceVariant else SxTokens.bleAccent,
                        modifier = Modifier.clickable(enabled = !scanning) { scope.launch { doScan() } }
                            .padding(4.dp))
                }
                if (scanNote.isNotEmpty()) {
                    Text(scanNote, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                scanned.forEach { d ->
                    val addr = jstr(d, "mac")
                    val nm = jstr(d, "name").ifEmpty { "未命名" }
                    val rssi = d.optInt("rssi", 0)
                    val dist = d.optDouble("distance", -1.0)
                    val connectable = d.optBoolean("connectable", false)
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(SxTokens.radiusSmall))
                            .clickable(enabled = connectable) { onPick(addr) }
                            .padding(vertical = 9.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(nm + "  " + rssi + "dBm" + (if (dist >= 0) " · " + fmtBleDist(dist) else ""),
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            Text(addr, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            if (connectable) "选用" else "广播地址·不可连",
                            fontSize = 10.5.sp,
                            color = if (connectable) SxTokens.bleAccent else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("系统已记录设备", fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface)
                if (loading) {
                    Text("读取中…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                list.forEach { d ->
                    val addr = jstr(d, "address")
                    val nm = jstr(d, "name").ifEmpty { "未命名设备" }
                    val isVehicle = d.optBoolean("vehicle", false)
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(SxTokens.radiusSmall))
                            .clickable { onPick(addr) }
                            .padding(vertical = 9.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                nm + if (isVehicle) "" else "  · 非车机",
                                fontSize = 13.sp,
                                color = if (isVehicle) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(addr, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (addr == bound) Text("当前", fontSize = 10.5.sp, color = SxTokens.ok)
                    }
                }
                if (bound.isNotEmpty()) {
                    Text("清除已绑定地址", fontSize = 11.sp, color = SxTokens.statusAccent,
                        modifier = Modifier.clickable {
                            scope.launch {
                                CarApi.bleClearMac(ctx)
                                onPick(null)
                            }
                        }.padding(vertical = 8.dp))
                }
                if (!loading && list.isEmpty()) {
                    Text(
                        "系统里暂时读不到车机记录：先自动搜索一次，或直接把地址填进来。",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = manual,
                    onValueChange = { manual = it.trim() },
                    singleLine = true,
                    label = { Text("手填地址 XX:XX:XX:XX:XX:XX", fontSize = 11.sp) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(manual.trim().uppercase()) }) { Text("用这个地址") }
        },
        dismissButton = { TextButton(onClick = { onPick(null) }) { Text("取消") } }
    )
}