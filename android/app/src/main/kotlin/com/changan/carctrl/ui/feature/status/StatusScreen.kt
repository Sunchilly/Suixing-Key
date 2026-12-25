package com.changan.carctrl.ui.feature.status

import com.changan.carctrl.ui.*
import com.changan.carctrl.ui.feature.control.*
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
fun StatusPage(onCredit: () -> Unit = {}) {
    val ctx = LocalContext.current
    // 数据与轮询都在 ViewModel 里，界面只订阅状态
    val vm = remember {
        androidx.lifecycle.ViewModelProvider(ctx as androidx.activity.ComponentActivity)
            .get(StatusViewModel::class.java)
    }
    val ui by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.start(ctx) }

    val snap = ui.snap
    val loading = ui.loading
    val fallbackModel = remember { CarModels.selected(ctx) }
    val model = ui.model ?: fallbackModel
    var paint by remember { mutableStateOf(SxPrefs.paint(ctx)) }
    var glView by remember { mutableStateOf<com.changan.carctrl.gl.SxGlView?>(null) }
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val bgCenter = if (dark) 0x1C232C else 0xF7F8FB
    val bgEdge = if (dark) 0x0A0E13 else 0xD3DAE6

    LaunchedEffect(paint) {
        glView?.setPaint(paint)
    }

    // 车况 → 3D 联动：哪扇门开着就让哪扇门打开，哪扇窗开着就让哪扇窗降下来
    LaunchedEffect(snap, glView, model.file) {
        val s = snap ?: return@LaunchedEffect
        var mask = 0
        s.doorsOpen.forEach {
            mask = mask or when (it) {
                "主驾" -> 1; "副驾" -> 2; "左后" -> 4; "右后" -> 8; else -> 0
            }
        }
        if (s.trunkOpen) mask = mask or 16
        s.windowsOpen.forEach {
            mask = mask or when (it) {
                "主驾" -> 32; "副驾" -> 64; "左后" -> 128; "右后" -> 256; else -> 0
            }
        }
        glView?.setOpen(mask)
        // 上锁时后视镜合起，解锁再展开（和真车一个观感）
        glView?.setMirrorFold(s.locked)
    }

    // 车牌：云端下发 → 直接贴到车模前后保险杠的牌照位（不再做角标）
    val shownPlate = snap?.plate.orEmpty().ifEmpty { SxPrefs.plate(ctx) }
    LaunchedEffect(glView, shownPlate) {
        glView?.setPlate(shownPlate.ifEmpty { null })
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().height(252.dp)
                .shadow(12.dp, RoundedCornerShape(SxTokens.radiusHero))
                .clip(RoundedCornerShape(SxTokens.radiusHero))
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color(0xFF000000 or bgCenter.toLong()), Color(0xFF000000 or bgEdge.toLong()))
                    )
                )
                // 手指落在车模上就只转车模：在 Initial 阶段直接消费，
                // 父级 verticalScroll 抢不到事件，页面不会跟着上下滚
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            val first = down.changes.firstOrNull { it.pressed } ?: continue
                            var last = first.position
                            while (true) {
                                val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                val ch = e.changes.firstOrNull { it.id == first.id } ?: break
                                val dx = ch.position.x - last.x
                                val dy = ch.position.y - last.y
                                last = ch.position
                                if (dx != 0f || dy != 0f) glView?.rotateBy(dx, dy)
                                e.changes.forEach { it.consume() }
                                if (!ch.pressed) break
                            }
                        }
                    }
                }
        ) {
            if (model.file != null) {
                // 换车型才重建视图；换漆只改 uniform，避免 SurfaceView 重建导致视角归零/黑闪
                androidx.compose.runtime.key(model.file) {
                    androidx.compose.ui.viewinterop.AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { c ->
                            com.changan.carctrl.gl.SxGlView(
                                c, "3D/${model.file}", paint,
                                bgCenter, bgEdge, if (dark) 1.7f else 1f
                            ).also { glView = it }
                        }
                    )
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("该车型暂无可视模型", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(
                Modifier.align(Alignment.TopStart).padding(14.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (dark) SxTokens.glassFillDark else SxTokens.glassFillLight)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    model.name, fontSize = 11.5.sp, fontWeight = FontWeight.Medium,
                    color = if (dark) SxTokens.glassLabelDark else SxTokens.glassLabelLight
                )
                Text(
                    "  ·  ${model.powerLabel}", fontSize = 10.sp,
                    color = if (dark) SxTokens.glassSubDark else SxTokens.glassSubLight
                )
            }

            // 车牌由 3D 内核贴在保险杠上，这里不再叠角标
        }

        // 车漆色板：只有颜色是云端不下发的，放车模卡外面，避免被 3D SurfaceView 抢触摸
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "车漆", fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.size(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SxPrefs.paints.forEach { (name, hex) ->
                    val on = paint == hex
                    Box(
                        Modifier.size(if (on) 22.dp else 18.dp)
                            .shadow(if (on) 5.dp else 0.dp, androidx.compose.foundation.shape.CircleShape)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(Color(0xFF000000 or hex.toLong()))
                            .clickable {
                                paint = hex
                                SxPrefs.setPaint(ctx, hex)
                                glView?.setPaint(hex)
                                toast(ctx, "车漆：$name")
                            }
                    )
                }
            }
        }

        val s = snap
        SxCard {
            SxSectionTitle("能量与续航", when {
                loading -> "读取中…"
                s?.updatedAt?.isNotEmpty() == true -> "${s?.updatedAt} 更新"
                else -> ""
            })
            Spacer(Modifier.height(6.dp))
            if (s?.error != null) {
                Text(s.error, fontSize = 13.sp, color = SxTokens.statusAccent)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onCredit) { Text("去「我的」登录") }
            } else {
                val fuel = s?.fuelLiters?.let { String.format(java.util.Locale.CHINA, "%.1f", it) } ?: "--"
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(fuel, fontSize = 44.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                    Text(" L", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    s?.fuelPct?.let {
                        Text("${Math.round(it)}%", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text("剩余油量", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth()) {
                    SxMetric("可续航", s?.rangeKm?.let { "${Math.round(it)} km" } ?: "-- km", Modifier.weight(1f))
                    SxMetric("预计满油续航", s?.fuelFullKm?.let { "${Math.round(it)} km" } ?: "-- km", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    SxMetric("总里程", s?.mileageKm?.let { "${Math.round(it)} km" } ?: "-- km", Modifier.weight(1f))
                    SxMetric("平均油耗",
                        s?.avgFuel?.let { String.format(java.util.Locale.CHINA, "%.1f", it) + " L/100" } ?: "--",
                        Modifier.weight(1f))
                }
                val soc = s?.soc
                // 只有混动/纯电车型才出电耗区；调试预览开关已按需求下线
                val hybrid = model.power != "fuel"
                if (hybrid) {
                    Spacer(Modifier.height(10.dp))
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(SxTokens.radiusSmall))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                            .padding(12.dp)
                    ) {
                        Row(Modifier.fillMaxWidth()) {
                            SxMetric("电量", soc?.let { "${Math.round(it)}%" } ?: "--", Modifier.weight(1f))
                            SxMetric("纯电续航", s?.evRangeKm?.let { "${Math.round(it)} km" } ?: "--", Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth()) {
                            SxMetric("综合续航", s?.totalRangeKm?.let { "${Math.round(it)} km" } ?: "--", Modifier.weight(1f))
                            SxMetric("平均电耗",
                                s?.avgElec?.takeIf { it > 0 }?.let {
                                    String.format(java.util.Locale.CHINA, "%.1f kWh/100", it)
                                } ?: "--",
                                Modifier.weight(1f))
                        }
                        // 充电状态：车端有字段才出（燃油车没这些键就不占位）
                        val chgLine = when {
                            s?.chargeOn == true -> buildString {
                                append("充电中")
                                s?.soc?.let { append(" · ${Math.round(it)}%") }
                                s?.chargeLeftMin?.takeIf { it > 0 }?.let { append(" · 约 ${Math.round(it)} 分钟充满") }
                            }
                            s?.chargeGunIn == true -> "已插枪 · 未充电"
                            s?.chargeOn == false -> "未在充电"
                            else -> ""
                        }
                        if (chgLine.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(6.dp)
                                        .clip(androidx.compose.foundation.shape.CircleShape)
                                        .background(
                                            if (s?.chargeOn == true) SxTokens.charge
                                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                        )
                                )
                                Spacer(Modifier.size(7.dp))
                                Text(
                                    chgLine, fontSize = 11.sp,
                                    color = if (s?.chargeOn == true) SxTokens.charge
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        SxCard {
            SxSectionTitle("车况速览")
            Spacer(Modifier.height(10.dp))
            if (s?.error != null) {
                Text(s.error, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (s != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SxVital("车锁", if (s.locked) "已锁" else "未锁", Modifier.weight(1f), warn = !s.locked)
                    SxVital("发动机", s.engineLabel, Modifier.weight(1f), warn = s.engineLabel == "运行中")
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SxVital("车门", if (s.doorsOpen.isEmpty()) "全关" else s.doorsOpen.joinToString("、") + " 开",
                        Modifier.weight(1f), warn = s.doorsOpen.isNotEmpty())
                    SxVital("车窗", if (s.windowsOpen.isEmpty()) "全关" else s.windowsOpen.joinToString("、") + " 开",
                        Modifier.weight(1f), warn = s.windowsOpen.isNotEmpty())
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SxVital("后备箱", if (s.trunkOpen) "已开启" else "已关闭", Modifier.weight(1f), warn = s.trunkOpen)
                    SxVital("引擎盖", if (s.hoodOpen) "已开启" else "已关闭", Modifier.weight(1f), warn = s.hoodOpen)
                }
            } else {
                Text("读取中…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        SxCard {
            SxSectionTitle("胎压监测", when {
                s == null -> ""
                s.tireWarn > 0 -> "kPa · ${s.tireWarn} 项异常"
                else -> "kPa · 胎压正常"
            })
            Spacer(Modifier.height(10.dp))
            val tires = s?.tires ?: emptyList()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TireCell(tires.getOrNull(0), Modifier.weight(1f))
                TireCell(tires.getOrNull(1), Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier.fillMaxWidth().height(30.dp)
                    .clip(RoundedCornerShape(SxTokens.radiusMicro))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Text("四轮对应实车位置 · 左前/右前 — 左后/右后", fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TireCell(tires.getOrNull(2), Modifier.weight(1f))
                TireCell(tires.getOrNull(3), Modifier.weight(1f))
            }
        }

        if (s != null && s.error == null) {
            var airBusy by remember { mutableStateOf(false) }
            var acTemp by remember { mutableStateOf(SxPrefs.acTemp(ctx)) }
            var acMode by remember { mutableStateOf(SxPrefs.acMode(ctx)) }
            var acWind by remember { mutableStateOf(SxPrefs.acWind(ctx)) }
            val scope = rememberCoroutineScope()
            val acModes = listOf("自动", "制冷", "制热", "通风")
            val acOn = s.acOn == true

            fun pushAir(on: Boolean) {
                scope.launch {
                    airBusy = true
                    if (on && SxPrefs.pin(ctx).isEmpty()) toast(ctx, "提示：还没设控车码，若车端要求会校验失败")
                    SxPrefs.setAc(ctx, acTemp, acMode, acWind)
                    val r = CarApi.air(ctx, on, acTemp, acMode, acWind)
                    airBusy = false
                    if (r.optBoolean("ok", false)) {
                        toast(ctx, if (on) "空调已开：${acModes[acMode]} · ${acTemp}°C · 风量 ${acWind} 档" else "空调已关")
                        vm.refresh(ctx)
                    } else toast(ctx, "失败：" + jstr(r, "msg", "error"))
                }
            }

            SxCard {
                SxSectionTitle("座舱气候", if (airBusy) "下发中…" else if (acOn) "运行中" else "已关闭")
                Spacer(Modifier.height(14.dp))

                // 左侧大状态 + 右侧圆形电源键（比 Switch 更贴整体卡片风格）
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (acOn) "${acModes[acMode]} · ${acTemp}°C" else "空调已关闭",
                            fontSize = 21.sp, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "车内 ${s.inTemp?.let { "${Math.round(it)}°C" } ?: "--"} · 车外 " +
                                (s.outTemp?.let { String.format(java.util.Locale.CHINA, "%.1f°C", it) } ?: "--") +
                                " · 风量 ${acWind} 档",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    AirPowerButton(acOn, !airBusy) { pushAir(!acOn) }
                }

                Spacer(Modifier.height(14.dp))
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(SxTokens.radiusSmall))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                        .padding(horizontal = 14.dp, vertical = 13.dp)
                ) {
                    Text("模式", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        acModes.forEachIndexed { i, n ->
                            AirModeTile(n, i == acMode, Modifier.weight(1f)) {
                                acMode = i
                                SxPrefs.setAc(ctx, acTemp, acMode, acWind)
                                if (acOn) pushAir(true)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    AirStepper(
                        label = "温度", value = "$acTemp°C",
                        onMinus = {
                            if (acTemp > 18) { acTemp--; SxPrefs.setAc(ctx, acTemp, acMode, acWind); if (acOn) pushAir(true) }
                        },
                        onPlus = {
                            if (acTemp < 32) { acTemp++; SxPrefs.setAc(ctx, acTemp, acMode, acWind); if (acOn) pushAir(true) }
                        }
                    )
                    Spacer(Modifier.height(10.dp))
                    AirStepper(
                        label = "风量", value = "$acWind 档",
                        onMinus = {
                            if (acWind > 1) { acWind--; SxPrefs.setAc(ctx, acTemp, acMode, acWind); if (acOn) pushAir(true) }
                        },
                        onPlus = {
                            if (acWind < 8) { acWind++; SxPrefs.setAc(ctx, acTemp, acMode, acWind); if (acOn) pushAir(true) }
                        }
                    )
                }
                Spacer(Modifier.height(9.dp))
                Text(
                    if (acOn) "改动会立即下发到车端" else "关着的时候改参数只存本机，下次开启会带上",
                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}


