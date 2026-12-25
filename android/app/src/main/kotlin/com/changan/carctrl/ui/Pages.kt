package com.changan.carctrl.ui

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

/* ============================ 车况 ============================ */

/** 车漆与车牌：本地偏好，存在 sx_native_ui（与车型映射同一份 SP） */
object SxPrefs {
    private const val SP = "sx_native_ui"

    /** 7 种车漆，与 web 版 PAINTS 一一对应 */
    val paints = listOf(
        "珍珠白" to 0xF4F5F7, "星耀银" to 0xBFC4CC, "深空灰" to 0x5C616B,
        "曜夜黑" to 0x14161B, "炽焰红" to 0xB3121C, "星际蓝" to 0x1D4E8F,
        "安第斯灰" to 0x3A3F44
    )

    fun paint(ctx: Context): Int =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt("paint", 0xF4F5F7)

    fun setPaint(ctx: Context, color: Int) {
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putInt("paint", color).apply()
    }

    fun paintName(color: Int): String =
        paints.firstOrNull { it.second == color }?.first ?: "珍珠白"

    fun plate(ctx: Context): String =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getString("plate", "").orEmpty()

    fun setPlate(ctx: Context, s: String) {
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
            .putString("plate", s.trim().take(8)).apply()
    }

    /** 控车码：原厂 App 里设置的 4~6 位数字，云端控车时随指令一起校验 */
    fun pin(ctx: Context): String =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getString("pin", "").orEmpty()

    fun setPin(ctx: Context, s: String) {
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
            .putString("pin", s.trim().take(6)).apply()
    }

    /** 油箱容量（L）：满油续航与油量百分比都按它算，默认 50 */
    fun tank(ctx: Context): Float =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getFloat("tank", 50f)

    fun setTank(ctx: Context, v: Float) {
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putFloat("tank", v).apply()
    }

    /** 空调偏好：温度 18~32、模式 0自动/1制冷/2制热/3通风、风量 1~8 档 */
    fun acTemp(ctx: Context): Int =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt("ac_temp", 24).coerceIn(18, 32)

    fun acMode(ctx: Context): Int =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt("ac_mode", 0).coerceIn(0, 3)

    fun acWind(ctx: Context): Int =
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getInt("ac_wind", 3).coerceIn(1, 8)

    fun setAc(ctx: Context, temp: Int, mode: Int, wind: Int) {
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
            .putInt("ac_temp", temp.coerceIn(18, 32))
            .putInt("ac_mode", mode.coerceIn(0, 3))
            .putInt("ac_wind", wind.coerceIn(1, 8)).apply()
    }
}

@Composable
fun StatusPage(onCredit: () -> Unit = {}) {
    val ctx = LocalContext.current
    var snap by remember { mutableStateOf<CarSnapshot?>(null) }
    var loading by remember { mutableStateOf(true) }
    var model by remember { mutableStateOf(CarModels.selected(ctx)) }
    var paint by remember { mutableStateOf(SxPrefs.paint(ctx)) }
    var glView by remember { mutableStateOf<com.changan.carctrl.gl.SxGlView?>(null) }
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val bgCenter = if (dark) 0x1C232C else 0xF7F8FB
    val bgEdge = if (dark) 0x0A0E13 else 0xD3DAE6

    LaunchedEffect(Unit) {
        while (true) {
            loading = true
            val r = CarData.load(ctx)
            snap = r
            // 车型/车牌都由云端下发：车型按 VIN 自动定一次，车牌只做本地缓存
            if (r.vin.isNotEmpty() || r.confCode.isNotEmpty()) model = CarModels.autoPick(ctx, r.vin, r.confCode)
            // 车牌由云端下发（carStatus.license），只做本地缓存给「我的」页展示，不再手动填
            if (!r.plate.isNullOrEmpty()) SxPrefs.setPlate(ctx, r.plate)
            loading = false
            kotlinx.coroutines.delay(60_000L)
        }
    }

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
                        snap = CarData.load(ctx)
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

/** 温度 / 风量这类 ±档位：中间只读数值，两侧方形圆角按钮 */
@Composable
private fun AirStepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        StepBtn("−", onMinus)
        Text(
            value, Modifier.padding(horizontal = 18.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        StepBtn("+", onPlus)
    }
}

@Composable
private fun StepBtn(symbol: String, onClick: () -> Unit) {
    Box(
        Modifier.size(30.dp)
            .clip(RoundedCornerShape(SxTokens.radiusMicro))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(symbol, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface)
    }
}

/** 空调模式：等宽分段块，选中态用主色实底，和卡片的圆角语言一致 */
@Composable
private fun AirModeTile(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(SxTokens.radiusMicro))
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
            )
            .clickable { onClick() }
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 空调电源键：圆形，开着是主色实底 + 光晕，关着是浅底 */
@Composable
private fun AirPowerButton(on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(46.dp)
            .shadow(if (on) 10.dp else 0.dp, androidx.compose.foundation.shape.CircleShape)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(
                if (on) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
            )
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (on) "关" else "开", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun TireCell(t: Tire?, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(SxTokens.radiusSmall))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(t?.label ?: "—", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(
            t?.kpa?.let { "${Math.round(it)} kPa" } ?: "--",
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            color = if (t?.warn == true) SxTokens.statusAccent else MaterialTheme.colorScheme.onSurface
        )
    }
}

/* ============================ 控车 ============================ */

private data class Cmd(val cmd: String, val label: String, val warn: Boolean = false)

private val commands = listOf(
    Cmd("UnLockDoor", "解锁"), Cmd("LockDoor", "闭锁"),
    Cmd("OpenWindow", "开车窗"), Cmd("CloseWindow", "关车窗"), Cmd("WindowSlit", "车窗留缝"),
    Cmd("OpenTrunk", "开尾门", true), Cmd("CloseTrunk", "关尾门"),
    Cmd("OpenEngine", "远程启动", true), Cmd("CloseEngine", "远程熄火", true),
    Cmd("RemoteSearchCar", "寻车"), Cmd("FlashLight", "闪灯"), Cmd("Whistle", "鸣笛", true),
    Cmd("OpenAir", "开空调"), Cmd("CloseAir", "关空调")
)

/** 蓝牙直连协议只认这 7 条，其余能力必须走云端，别在近场模式下摆一排按不动的按钮 */
private val bleCapable = setOf(
    "UnLockDoor", "LockDoor", "OpenWindow", "CloseWindow",
    "RemoteSearchCar", "OpenTrunk", "CloseTrunk"
)

@Composable
fun ControlPage(
    mode: String,
    onSwitchMode: () -> Unit = {},
    onOpenLogin: () -> Unit = {}
) {    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf("") }
    var bleOn by remember { mutableStateOf(false) }
    var bleText by remember { mutableStateOf("未开通") }
    var autoUnlock by remember { mutableStateOf(false) }
    var autoLock by remember { mutableStateOf(false) }
    var macBound by remember { mutableStateOf("") }
    var macPicker by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        // 进控车页先把蓝牙运行时权限要到，没有它扫描和直连都会被系统按掉
        CarApi.blePerm(ctx)
        val st = CarApi.bleStatus(ctx)
        bleOn = st.optBoolean("hasKey", false) || st.optBoolean("ready", false)
        bleText = jstr(st, "permissionMsg", "msg", "message")
            .ifEmpty { if (bleOn) "数字钥匙已安装，可直接蓝牙控车" else "未开通，点右侧向云端申请" }
        autoUnlock = st.optBoolean("autoNear", false)
        autoLock = st.optBoolean("autoLock", false)
        macBound = jstr(st, "vehicleMac")
        if (macBound.isEmpty()) {
            val pd = CarApi.blePairedDevices(ctx)
            macBound = jstr(pd, "bound")
        }
    }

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
            SxSectionTitle("蓝牙数字钥匙", if (bleOn) "已开通" else "未开通")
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
                        if (macBound.isEmpty()) "未绑定 · 点此自动搜索附近车机"
                        else "已绑定车机地址 · 点按可改",
                        fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text("选择 ›", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(10.dp))
            Text(bleText, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            SxWideButton(if (bleOn) "更新蓝牙钥匙" else "下载蓝牙钥匙") {
                scope.launch {
                    toast(ctx, "正在申请车钥匙，可能需要 1~2 分钟…")
                    val r = CarApi.bleProvision(ctx)
                    val ok = r.optBoolean("ok", false)
                    val needLogin = r.optBoolean("needWylLogin", false)
                    toast(ctx, if (ok) "钥匙已就绪" else "开通失败：" + jstr(r, "msg", "error").ifEmpty { "云端未签发" })
                    if (ok) {
                        bleOn = true
                    } else if (needLogin) {
                        // 本地没有任何登录凭据时才回登录页；账号态已登录一律直接用
                        onOpenLogin()
                    }
                }
            }
            if (macPicker) MacPicker(ctx, macBound) { picked ->
                macPicker = false
                scope.launch {
                    if (picked != null) {
                        val r = CarApi.bleBindMac(ctx, picked)
                        val ok = r.optBoolean("ok", false)
                        toast(ctx, jstr(r, "msg", "error").ifEmpty { if (ok) "已绑定" else "绑定失败" })
                    }
                    // 绑定 / 清除 / 取消 之后都重新读一次真实状态，避免界面停在旧地址上
                    macBound = jstr(CarApi.bleStatus(ctx), "vehicleMac")
                }
            }
        }

        SxCard {
            SxSectionTitle("无感控车")
            Spacer(Modifier.height(6.dp))
            SwitchRow("近车自动解锁", autoUnlock) { v ->
                autoUnlock = v
                scope.launch {
                    val r = CarApi.setAutoUnlock(ctx, v)
                    if (!r.optBoolean("ok", true)) toast(ctx, "设置失败：" + jstr(r, "msg", "error"))
                }
            }
            SwitchRow("离车自动上锁", autoLock) { v ->
                autoLock = v
                scope.launch {
                    val r = CarApi.setAutoLock(ctx, v)
                    if (!r.optBoolean("ok", true)) toast(ctx, "设置失败：" + jstr(r, "msg", "error"))
                }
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
@Composable
private fun BleStatusBar(onBind: () -> Unit) {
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
            if (binding) "连接中…" else if (ready) "已连" else "配对",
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
private fun fmtBleDist(m: Double): String = when {
    m < 0 -> "距离未知"
    m < 1.0 -> "1 米内"
    m < 10.0 -> String.format(java.util.Locale.CHINA, "约 %.1f 米", m)
    else -> "较远"
}

/* ============================ 远程照片 ============================ */
/** 缩略图候选：媒体 CDN 的签名 URL 一旦改了 query 就可能 403，
 *  所以先试「原样」，再试压过质量/缩放的（省流量），都失败再退回原始串 */
private fun photoThumbs(o: JSONObject): List<String> {
    val raw = o.optString("thumbnail", "").ifEmpty { o.optString("url", "") }
    if (raw.isEmpty()) return emptyList()
    val https = if (raw.startsWith("http:")) "https:" + raw.removePrefix("http:") else raw
    val light = https
        .replace(Regex("quality=\\d+(\\.\\d+)?"), "quality=0.6")
        .replace(Regex("scale=\\d+(\\.\\d+)?"), "scale=0.4")
    return listOf(https, light, raw).distinct()
}

private fun photoFull(o: JSONObject): String {
    val u = o.optString("url", "").ifEmpty { o.optString("thumbnail", "") }
    return if (u.startsWith("http:")) "https:" + u.removePrefix("http:") else u
}

/** 从文件名 `_F_123` 这类标记判方向：F 前 / D 左 / R 后 / P 右，没有就是车内 */
private fun photoDir(o: JSONObject): String {
    val n = o.optString("name", "")
    val m = Regex("_([FDRP])_\\d+").find(n.uppercase()) ?: return "车内"
    return when (m.groupValues[1]) {
        "F" -> "前视"; "D" -> "左视"; "R" -> "后视"; "P" -> "右视"; else -> "车内"
    }
}

@Composable
private fun NetImage(urls: List<String>, modifier: Modifier) {
    val bmp by produceState<android.graphics.Bitmap?>(initialValue = null, urls) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            var hit: android.graphics.Bitmap? = null
            for (u in urls) {
                hit = try {
                    val c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                    c.connectTimeout = 8000
                    c.readTimeout = 15000
                    c.instanceFollowRedirects = true
                    val code = c.responseCode
                    if (code !in 200..299) {
                        android.util.Log.w("sxphoto", "HTTP $code ← $u")
                        null
                    } else c.inputStream.use { android.graphics.BitmapFactory.decodeStream(it) }
                } catch (e: Exception) {
                    android.util.Log.w("sxphoto", "FAIL ${e.javaClass.simpleName}: ${e.message} ← $u")
                    null
                }
                if (hit != null) {
                    android.util.Log.i("sxphoto", "OK ← $u")
                    break
                }
            }
            hit
        }
    }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
    } else {
        Box(
            modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center
        ) { Text("…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** 车外拍照的判定：文件名里带 `_F_/_D_/_R_/_P_` 方向标记；没有标记的是车内任务 */
private fun isOutsidePhoto(o: JSONObject): Boolean =
    Regex("_([FDRP])_\\d+").containsMatchIn(o.optString("name", "").uppercase())

@Composable
private fun PhotoAlbum(ctx: Context, onClose: () -> Unit) {
    var rows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }
    var full by remember { mutableStateOf<JSONObject?>(null) }
    var tab by remember { mutableStateOf(0) }   // 0 全部 / 1 车外 / 2 车内

    LaunchedEffect(Unit) {
        // 多页聚合：车外一次任务出 4 张，只取第一页会让更早的车内拍照被挤出窗口，
        // 看起来永远“车内 0”。这里按页往下翻，累计到 1000 条或翻到不足一页为止。
        val list = mutableListOf<JSONObject>()
        var page = 0
        var pages = 0
        var msg = ""
        while (page < 5) {
            val r = CarApi.photos(ctx, page, 200)
            val arr = r.optJSONArray("list")
            pages++
            if (arr == null) {
                if (page == 0) msg = jstr(r, "msg", "error")
                break
            }
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
            if (arr.length() < 200) break
            page++
        }
        android.util.Log.i(
            "sxphoto",
            "photos=${list.size} pages=$pages inCar=" + list.count { !isOutsidePhoto(it) }
        )
        rows = list
        if (list.isEmpty()) err = msg.ifEmpty { "还没有远程照片" }
        loading = false
    }

    val outside = rows.filter { isOutsidePhoto(it) }
    val inside = rows.filter { !isOutsidePhoto(it) }
    val shown = when (tab) { 0 -> rows; 1 -> outside; else -> inside }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        androidx.compose.material3.Surface(
            shape = RoundedCornerShape(SxTokens.radiusHero),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(0.94f).heightIn(max = 600.dp)
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("远程照片", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "车外 ${outside.size} · 车内 ${inside.size} · 已扫 ${rows.size} 条",
                            fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        "关闭", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .clickable { onClose() }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AlbumTab("全部 ${rows.size}", tab == 0, Modifier.weight(1f)) { tab = 0 }
                    AlbumTab("车外 ${outside.size}", tab == 1, Modifier.weight(1f)) { tab = 1 }
                    AlbumTab("车内 ${inside.size}", tab == 2, Modifier.weight(1f)) { tab = 2 }
                }
                Spacer(Modifier.height(12.dp))
                when {
                    loading -> Text("读取中…", fontSize = 12.sp)
                    shown.isEmpty() -> Text(
                        if (tab == 2) {
                            "还没有车内照片。车内拍照需要车辆通电且信号良好，下发成功后照片会出现在这里。"
                        } else err.ifEmpty { "还没有车外照片，点「车外拍照」下发一次" },
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    else -> LazyColumn(Modifier.heightIn(max = 480.dp)) {
                        // 车外照一次任务 4 张，按任务分组后固定方位排列，不会出现每栏顺序不一样
                        val blocks = if (tab == 2) {
                            shown.groupBy { jstr(it, "time").take(10) }.toList().sortedByDescending { it.first }
                                .map { (day, l) -> day to l.sortedByDescending { jstr(it, "time") } }
                        } else {
                            shown.groupBy { jstr(it, "task_id").ifEmpty { jstr(it, "id").take(8) } }
                                .toList()
                                .sortedByDescending { it.second.maxOfOrNull { o -> jstr(o, "time") } ?: "" }
                                .map { (_, l) -> jstr(l.first(), "time").take(10) to l }
                        }
                        items(blocks, key = { (k, l) -> "b_${k}_${l.firstOrNull()?.optString("id")}" }) { (day, list) ->
                            Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
                                Row(
                                    Modifier.fillMaxWidth().padding(bottom = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        if (day.length >= 10) day.substring(5).replace('-', '/') else day,
                                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.size(8.dp))
                                    Text(
                                        "${list.size} 张 · ${jstr(list.first(), "time").drop(11).take(5)}",
                                        fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (tab == 2) {
                                    list.chunked(2).forEach { row ->
                                        Row(
                                            Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            row.forEach { o -> PhotoCell(o, Modifier.weight(1f)) { full = it } }
                                            repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                } else {
                                    // 固定方位：左上 前视 · 右上 左视 / 左下 右视 · 右下 后视
                                    val order = listOf("前视", "左视", "右视", "后视")
                                    val byDir = list.associateBy { photoDir(it) }
                                    order.chunked(2).forEach { pair ->
                                        Row(
                                            Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            pair.forEach { dir ->
                                                val o = byDir[dir]
                                                if (o != null) PhotoCell(o, Modifier.weight(1f)) { full = it }
                                                else PhotoSlot(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    full?.let { o ->
        AlertDialog(
            onDismissRequest = { full = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(photoDir(o), fontSize = 16.sp)
                    Spacer(Modifier.size(8.dp))
                    Text(
                        jstr(o, "time").let { if (it.length >= 16) it.substring(5, 16).replace("T", " ") else it },
                        fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            text = {
                NetImage(
                    listOf(photoFull(o), o.optString("thumbnail", "")).filter { it.isNotEmpty() }.distinct(),
                    Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(SxTokens.radiusSmall))
                )
            },
            confirmButton = { TextButton(onClick = { full = null }) { Text("返回列表") } }
        )
    }
}

/** 相册单元格：4:3 大图 + 方位角标，两列并排也能看清 */
@Composable
private fun PhotoCell(o: JSONObject, modifier: Modifier, onClick: (JSONObject) -> Unit) {
    Box(
        modifier.aspectRatio(4f / 3f)
            .clip(RoundedCornerShape(SxTokens.radiusInner))
            .clickable { onClick(o) }
    ) {
        NetImage(photoThumbs(o), Modifier.fillMaxSize())
        Text(
            photoDir(o),
            fontSize = 9.5.sp, color = Color.White,
            modifier = Modifier.align(Alignment.BottomStart)
                .padding(5.dp)
                .clip(RoundedCornerShape(SxTokens.radiusMicro))
                .background(SxTokens.scrim)
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

/** 该任务没拍到这个方位时占位，保证 4 格方位始终固定 */
@Composable
private fun PhotoSlot(modifier: Modifier) {
    Box(
        modifier.aspectRatio(4f / 3f)
            .clip(RoundedCornerShape(SxTokens.radiusInner))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
        contentAlignment = Alignment.Center
    ) { Text("未拍", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun AlbumTab(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(SxTokens.radiusSmall))
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
            .clickable { onClick() }
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CmdButton(c: Cmd, busy: Boolean, modifier: Modifier, onClick: () -> Unit) {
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
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/* ============================ 轨迹 ============================ */

@Composable
fun TracePage() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val days = remember { listOf("今天", "昨天", "近 7 天", "全部") }
    var sel by remember { mutableStateOf(0) }
    var all by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var points by remember { mutableStateOf<List<Pair<Double, Double>>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }

    fun load() {
        scope.launch {
            loading = true
            err = ""
            points = emptyList()
            val r = CarApi.trajectory(ctx, "")
            val parr = r.optJSONArray("points")
            if (parr != null) {
                val list = mutableListOf<Pair<Double, Double>>()
                for (i in 0 until parr.length()) {
                    val p = parr.optJSONObject(i) ?: continue
                    val lng = jnum(p, "lng", "lon", "longitude")
                    val lat = jnum(p, "lat", "latitude")
                    if (lng != null && lat != null) list.add(lng to lat)
                }
                points = list
            }
            val arr = r.optJSONArray("data") ?: r.optJSONArray("list")
            val list = mutableListOf<JSONObject>()
            if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
            all = list
            if (list.isEmpty() && points.isEmpty()) {
                err = jstr(r, "msg", "error").ifEmpty { "暂无轨迹记录" }
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) { load() }

    // 接口一次返回全部历史行程（带 startTime），筛选在本地按日期做
    val rows = remember(all, sel) {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
        val dayOf = { offset: Int ->
            val c = java.util.Calendar.getInstance()
            c.add(java.util.Calendar.DAY_OF_YEAR, -offset)
            fmt.format(c.time)
        }
        val today = dayOf(0)
        val yesterday = dayOf(1)
        when (sel) {
            0 -> all.filter { jstr(it, "startTime").startsWith(today) }
            1 -> all.filter { jstr(it, "startTime").startsWith(yesterday) }
            2 -> all.filter { o ->
                val d = jstr(o, "startTime").take(10)
                d.isNotEmpty() && d >= dayOf(6) && d <= today
            }
            else -> all
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            days.forEachIndexed { i, d -> SxChip(d, i == sel) { sel = i } }
        }

        // 里程/油耗汇总：按当前筛选口径累加（每条行程的 km 是里程、oil 是该段耗油升数）
        if (rows.isNotEmpty()) {
            val kmSum = rows.sumOf { jnum(it, "km", "mileage", "distance") ?: 0.0 }
            val oilSum = rows.sumOf { jnum(it, "oil", "fuelCost", "oilCost") ?: 0.0 }
            val per100 = if (kmSum > 0.5 && oilSum > 0) oilSum / kmSum * 100 else null
            SxCard {
                SxSectionTitle("汇总", days[sel])
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    SxMetric(
                        "总里程",
                        String.format(java.util.Locale.CHINA, "%.1f km", kmSum),
                        Modifier.weight(1f)
                    )
                    SxMetric("行程", "${rows.size} 次", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    SxMetric(
                        "总油耗",
                        if (oilSum > 0) String.format(java.util.Locale.CHINA, "%.1f L", oilSum) else "--",
                        Modifier.weight(1f)
                    )
                    SxMetric(
                        "平均油耗",
                        per100?.let { String.format(java.util.Locale.CHINA, "%.1f L/100km", it) } ?: "--",
                        Modifier.weight(1f)
                    )
                }
            }
        }

        SxCard {
            SxSectionTitle("行程记录", if (loading) "读取中…" else "${rows.size} 条 · ${days[sel]}")
            Spacer(Modifier.height(8.dp))
            when {
                err.isNotEmpty() -> Text(err, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                points.isNotEmpty() -> {
                    Text("本日轨迹点 ${points.size} 个", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        points.take(3).joinToString("\n") { (lng, lat) ->
                            String.format(java.util.Locale.CHINA, "%.5f, %.5f", lng, lat)
                        },
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> rows.forEach { t ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                jstr(t, "startTime", "start", "beginTime").ifEmpty { "行程" },
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                jstr(t, "startAddress", "startAddr").ifEmpty { "—" },
                                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                jnum(t, "km", "mileage", "distance")
                                    ?.let { String.format(java.util.Locale.CHINA, "%.1f km", it) } ?: "",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            jnum(t, "oil", "fuelCost", "oilCost")?.takeIf { it > 0 }?.let {
                                Text(
                                    String.format(java.util.Locale.CHINA, "%.1f L", it),
                                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/* ============================ 维保 ============================ */

private fun chkLabel(s: String): String = when (s.lowercase()) {
    "normal" -> "正常"; "risk", "warning" -> "风险"; "fault", "error" -> "故障"; else -> "--"
}

@Composable
private fun chkColor(s: String): Color = when (s.lowercase()) {
    "fault", "error" -> SxTokens.statusAccent
    "risk", "warning" -> SxTokens.warn
    "normal" -> SxTokens.ok
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun MaintPage() {
    val ctx = LocalContext.current
    var check by remember { mutableStateOf<JSONObject?>(null) }
    var maint by remember { mutableStateOf<JSONObject?>(null) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        loading = true
        maint = CarApi.maint(ctx)
        check = CarApi.carcheck(ctx)
        loading = false
    }

    val res = check?.optJSONObject("result")
    val st = jstr(res, "status")
    val score = jnum(res, "score")

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SxCard {
            SxSectionTitle("官方体检", if (loading) "云端检测中…" else jstr(res, "checkTime"))
            Spacer(Modifier.height(8.dp))
            if (res == null) {
                Text(
                    jstr(check, "msg", "error").ifEmpty { if (loading) "检测中…" else "暂无体检数据" },
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        score?.let { "${Math.round(it)}" } ?: "--",
                        fontSize = 42.sp, fontWeight = FontWeight.Bold, color = chkColor(st)
                    )
                    Text(" 分", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                }
                Text(
                    if (st == "normal") "车辆状态良好" else "车辆状态：" + chkLabel(st),
                    fontSize = 13.sp, color = chkColor(st)
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    SxMetric("正常", (jnum(res, "normalCount")?.toInt() ?: 0).toString(), Modifier.weight(1f), SxTokens.ok)
                    SxMetric("风险", (jnum(res, "riskCount")?.toInt() ?: 0).toString(), Modifier.weight(1f), SxTokens.warn)
                    SxMetric("故障", (jnum(res, "faultCount")?.toInt() ?: 0).toString(), Modifier.weight(1f), SxTokens.statusAccent)
                }
            }
        }

        val m = maint
        SxCard {
            SxSectionTitle("保养进度", if (loading) "" else jstr(m, "msg", "error"))
            Spacer(Modifier.height(10.dp))
            val remain = jnum(m, "mileLeft")
            val days = jnum(m, "dayLeft")
            if (m == null || (remain == null && days == null)) {
                Text("暂无保养数据", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        remain?.let { "${Math.round(it)}" } ?: "--",
                        fontSize = 34.sp, fontWeight = FontWeight.Bold,
                        color = if ((remain ?: 99999.0) <= 1000) SxTokens.statusAccent else MaterialTheme.colorScheme.onSurface
                    )
                    Text(" km 后可保养", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (days != null) Text(
                    if (days >= 0) "还有 ${Math.round(days)} 天" else "已超期 ${Math.round(-days)} 天",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    SxMetric("上次保养", jnum(m, "lastMile")?.let { "${Math.round(it)} km" } ?: "--", Modifier.weight(1f))
                    SxMetric("下次保养", jnum(m, "maintainMile")?.let { "${Math.round(it)} km" } ?: "--", Modifier.weight(1f))
                    SxMetric("当前里程", jnum(m, "totalMile")?.let { "${Math.round(it)} km" } ?: "--", Modifier.weight(1f))
                }
            }
        }

        val advices = m?.optJSONArray("advices")
        if (advices != null && advices.length() > 0) {
            SxCard {
                SxSectionTitle("零部件建议", "${advices.length()} 项")
                Spacer(Modifier.height(10.dp))
                for (i in 0 until minOf(advices.length(), 10)) {
                    val a = advices.optJSONObject(i) ?: continue
                    val urgent = a.optBoolean("emergency", false)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                jstr(a, "name").ifEmpty { "零部件 ${i + 1}" },
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface
                            )
                            val sub = buildString {
                                val nv = jnum(a, "nextMileage")
                                if (nv != null) append(if (nv > 0) "还可行驶 ${Math.round(nv)} km" else "已超 ${Math.round(-nv)} km")
                                val nt = jnum(a, "nextTime")
                                if (nt != null) {
                                    if (isNotEmpty()) append(" · ")
                                    append(if (nt >= 0) "约 ${Math.round(nt)} 天" else "超期 ${Math.round(-nt)} 天")
                                }
                                if (isEmpty()) append(jstr(a, "mark", "advise"))
                            }
                            Text(sub, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val pct = jnum(a, "remainPct")
                        Text(
                            (if (urgent) "紧急 · " else "") + (pct?.let { "${Math.round(it)}%" } ?: "--"),
                            fontSize = 12.sp,
                            color = if (urgent) SxTokens.statusAccent
                            else if ((pct ?: 100.0) <= 20) SxTokens.warn
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        val groups = res?.optJSONArray("details")
        if (groups != null && groups.length() > 0) {
            SxCard {
                var total = 0
                for (i in 0 until groups.length()) total += (groups.optJSONObject(i)?.optJSONArray("child")?.length() ?: 0)
                SxSectionTitle("体检明细", "$total 项")
                Spacer(Modifier.height(8.dp))
                for (i in 0 until minOf(groups.length(), 8)) {
                    val g = groups.optJSONObject(i) ?: continue
                    Text(
                        jstr(g, "itemName").ifEmpty { "检查项 ${i + 1}" },
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
                    )
                    val kids = g.optJSONArray("child") ?: continue
                    for (j in 0 until minOf(kids.length(), 10)) {
                        val x = kids.optJSONObject(j) ?: continue
                        val xs = jstr(x, "status")
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                jstr(x, "itemName").ifEmpty { "—" }, Modifier.weight(1f),
                                fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                jstr(x, "mapValue").ifEmpty { jstr(x, "description").ifEmpty { chkLabel(xs) } },
                                fontSize = 12.sp, color = chkColor(xs)
                            )
                        }
                    }
                }
            }
        }

        val records = m?.optJSONArray("records")
        if (records != null && records.length() > 0) {
            SxCard {
                SxSectionTitle("维保记录", "${records.length()} 条")
                Spacer(Modifier.height(8.dp))
                for (i in 0 until minOf(records.length(), 10)) {
                    val x = records.optJSONObject(i) ?: continue
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                jstr(x, "time").let { if (it.length >= 10) it.substring(0, 10) else it }
                                    .ifEmpty { "—" },
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                jnum(x, "mile")?.let { "${Math.round(it)} km" } ?: "",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        val items = x.optJSONArray("items")
                        val txt = if (items != null) (0 until items.length()).joinToString("、") {
                            items.optString(it, "")
                        } else ""
                        if (txt.isNotEmpty()) Text(txt, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val dealer = jstr(x, "dealer")
                        if (dealer.isNotEmpty()) Text(dealer, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/* ============================ 我的 ============================ */

@Composable
fun MinePage(onOpenLogin: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var app by remember { mutableStateOf<JSONObject?>(null) }
    var model by remember { mutableStateOf(CarModels.selected(ctx)) }
    var paint by remember { mutableStateOf(SxPrefs.paint(ctx)) }
    var pickingPaint by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        info = CarApi.tokenInfo(ctx)
        app = CarApi.appInfo(ctx)
    }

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
                        if (logged) "uid：" + jstr(info, "uid").ifEmpty { "—" }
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
                        info = CarApi.tokenInfo(ctx)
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
private fun MacPicker(ctx: Context, bound: String, onPick: (String?) -> Unit) {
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
                Text("系统已配对设备", fontSize = 12.sp, fontWeight = FontWeight.Medium,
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
                        "系统里没有已配对设备：先在手机蓝牙设置里配对车机，或直接手填地址。",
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
