package com.changan.carctrl.ui

import com.changan.carctrl.SxLog
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.changan.carctrl.ui.feature.status.StatusPage
import com.changan.carctrl.ui.feature.control.ControlPage
import com.changan.carctrl.ui.feature.trace.TracePage
import com.changan.carctrl.ui.feature.maint.MaintPage
import com.changan.carctrl.ui.feature.mine.MinePage
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

/**
 * 随行 · 原生主界面（Kotlin + Compose；3D 走 C++/NDK 的 sx_gl 内核）
 * 令牌与 docs/设计规范.md 一致；业务能力全部复用 ApiBridge/BleBridge，不另开通道。
 */
data class SxTab(val key: String, val label: String)

private val tabs = listOf(
    SxTab("status", "车况"),
    SxTab("control", "控车"),
    SxTab("trace", "轨迹"),
    SxTab("maint", "维保"),
    SxTab("me", "我的")
)

class NativeMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 日志级别按设置同步一次；顺手挂上崩溃兜底，闪退至少留得下栈
        com.changan.carctrl.SxLog.init(this)
        com.changan.carctrl.CrashGuard.install(this)
        // 近车服务自愈：两个开关任一开着，但服务不在（被系统回收 / 被强制停止 / 重启后没赶上广播），
        // 打开 App 就把它拉回来。否则一旦被杀，不手动拨开关它就永远不会自己恢复。
        try {
            val sp = getSharedPreferences("dk_vkey", MODE_PRIVATE)
            if (sp.getBoolean(com.changan.carctrl.ble.NearUnlockService.PREF_ENABLED, false) ||
                sp.getBoolean(com.changan.carctrl.ble.NearUnlockService.PREF_AUTO_LOCK, false)
            ) {
                com.changan.carctrl.ble.NearUnlockService.start(this)
                // 装了就用：没加白就弹一次系统「允许后台运行」，普通人不用连电脑敲命令
                if (!com.changan.carctrl.PowerOpt.ignored(this)) {
                    window.decorView.postDelayed({
                        try {
                            com.changan.carctrl.PowerOpt.askOnce(this, false)
                        } catch (_: Throwable) {
                        }
                    }, 1200L)
                }
            }
        } catch (_: Throwable) {
        }
        // 沉浸式：内容自己画到状态栏/导航栏区域下面，栏本身透明
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        setContent { SxTheme { SxApp() } }
    }
}

@Composable
fun SxApp() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    var current by remember { mutableStateOf("status") }
    var ctrlMode by remember { mutableStateOf("cloud") }
    var updInfo by remember { mutableStateOf<SxUpdater.Info?>(null) }
    var showLogin by remember { mutableStateOf(false) }
    var epoch by remember { mutableStateOf(0) }          // 登录态变化后强制刷新页面数据

    LaunchedEffect(Unit) {
        ctrlMode = jstr(CarApi.bleStatus(ctx), "ctrlMode").ifEmpty { "cloud" }
    }

    // 启动静默检查更新：六小时内只查一次，命中新版本才弹窗
    LaunchedEffect(Unit) {
        if (System.currentTimeMillis() - SxUpdater.lastCheckAt(ctx) < 6L * 3600_000L) return@LaunchedEffect
        val r = withContext(Dispatchers.IO) { SxUpdater.check(ctx) }
        if (r.ok) {
            SxUpdater.markChecked(ctx, r.info?.versionCode ?: 0)
            val info = r.info
            if (info != null && SxUpdater.isNewer(ctx, info)) updInfo = info
        }
    }

    // 状态栏 / 手势条上的图标颜色跟着主题走（浅色底用深色图标），不跟主题就会白字压白底看不清
    SideEffect {
        val act = ctx as? android.app.Activity ?: return@SideEffect
        val c = WindowInsetsControllerCompat(act.window, act.window.decorView)
        c.isAppearanceLightStatusBars = !dark
        c.isAppearanceLightNavigationBars = !dark
    }

    fun switchMode(m: String) {
        ctrlMode = m
        scope.launch { CarApi.setCtrlMode(ctx, m) }
        toast(ctx, if (m == "ble") "已切到蓝牙通道" else "已切到云端通道")
    }

    // 登录页：全屏覆盖，登录成功回到主界面并让各页重新取数
    if (showLogin) {
        LoginPage(
            onClose = { showLogin = false },
            onLoggedIn = {
                showLogin = false
                epoch += 1
                toast(ctx, "已登录")
            }
        )
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            SxTopBar(
                title = tabs.first { it.key == current }.label,
                trailing = null
            )
        },
        bottomBar = {
            SxBottomBar(current) { current = it }
        }
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 16.dp)
        ) {
            Box(Modifier.fillMaxSize()) {
                androidx.compose.runtime.key(epoch) {
                    when (current) {
                        "status" -> StatusPage(onCredit = { current = "me" })
                        "control" -> ControlPage(ctrlMode,
                            onSwitchMode = { switchMode(if (ctrlMode == "ble") "cloud" else "ble") },
                            onOpenLogin = { showLogin = true })
                        "trace" -> TracePage()
                        "maint" -> MaintPage()
                        else -> MinePage(onOpenLogin = { showLogin = true })
                    }
                }
            }
        }
    }

    updInfo?.let { info ->
        SxUpdateDialog(
            info = info,
            currentCode = SxUpdater.currentCode(ctx),
            onDismiss = { updInfo = null }
        )
    }
}

/** 顶部栏：大标题左对齐，右侧留给页面自己的快捷操作（控车页用来切通道） */
@Composable
private fun SxTopBar(title: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title, fontSize = 23.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Box(Modifier.height(32.dp), contentAlignment = Alignment.CenterEnd) {
            trailing?.invoke()
        }
    }
}

/** 底部导航：自绘线性图标 + 文字，选中态用主色，跟整页同一套描边语言 */
@Composable
private fun SxBottomBar(current: String, onPick: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        tabs.forEach { tab ->
            val on = current == tab.key
            val col = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Column(
                Modifier.weight(1f)
                    .clip(RoundedCornerShape(SxTokens.radiusInner))
                    .clickable { onPick(tab.key) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Canvas(Modifier.size(21.dp)) { sxIcon(tab.key, col) }
                Spacer(Modifier.height(4.dp))
                Text(
                    tab.label, fontSize = 10.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = col
                )
            }
        }
    }
}

/** 五个页签的线性图标（车 / 方向盘 / 路线 / 螺母 / 人），统一 1.7dp 描边、圆角端点 */
private fun DrawScope.sxIcon(key: String, color: Color) {
    val w = size.width
    val h = size.height
    val cx = w / 2f
    val cy = h / 2f
    val sw = h * 0.085f
    val st = Stroke(width = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    when (key) {
        "status" -> {
            val p = Path().apply {
                moveTo(w * 0.10f, cy + h * 0.06f)
                lineTo(w * 0.24f, cy - h * 0.16f)
                lineTo(w * 0.76f, cy - h * 0.16f)
                lineTo(w * 0.90f, cy + h * 0.06f)
                lineTo(w * 0.90f, cy + h * 0.20f)
                lineTo(w * 0.10f, cy + h * 0.20f)
                close()
            }
            drawPath(p, color, style = st)
            drawCircle(color, h * 0.085f, Offset(w * 0.29f, cy + h * 0.22f))
            drawCircle(color, h * 0.085f, Offset(w * 0.71f, cy + h * 0.22f))
        }
        "control" -> {
            drawCircle(color, h * 0.34f, Offset(cx, cy), style = st)
            drawCircle(color, h * 0.09f, Offset(cx, cy), style = st)
            drawLine(color, Offset(cx, cy - h * 0.09f), Offset(cx, cy - h * 0.34f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(color, Offset(cx - w * 0.08f, cy + h * 0.06f), Offset(cx - w * 0.28f, cy + h * 0.25f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(color, Offset(cx + w * 0.08f, cy + h * 0.06f), Offset(cx + w * 0.28f, cy + h * 0.25f), sw, androidx.compose.ui.graphics.StrokeCap.Round)
        }
        "trace" -> {
            val p = Path().apply {
                moveTo(w * 0.12f, cy + h * 0.22f)
                lineTo(w * 0.36f, cy - h * 0.14f)
                lineTo(w * 0.58f, cy + h * 0.08f)
                lineTo(w * 0.88f, cy - h * 0.22f)
            }
            drawPath(p, color, style = st)
            drawCircle(color, h * 0.075f, Offset(w * 0.12f, cy + h * 0.22f))
            drawCircle(color, h * 0.075f, Offset(w * 0.88f, cy - h * 0.22f))
        }
        "maint" -> {
            val r = h * 0.31f
            val p = Path()
            for (i in 0..5) {
                val a = Math.toRadians((60.0 * i - 90.0))
                val x = cx + (r * cos(a)).toFloat()
                val y = cy + (r * sin(a)).toFloat()
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
            drawPath(p, color, style = st)
            drawCircle(color, h * 0.10f, Offset(cx, cy), style = st)
        }
        else -> {
            drawCircle(color, h * 0.145f, Offset(cx, cy - h * 0.13f), style = st)
            val p = Path().apply {
                moveTo(w * 0.24f, cy + h * 0.32f)
                cubicTo(w * 0.27f, cy + h * 0.02f, w * 0.73f, cy + h * 0.02f, w * 0.76f, cy + h * 0.32f)
            }
            drawPath(p, color, style = st)
        }
    }
}

/** 控车通道胶囊：点一下在云端 / 蓝牙之间切（现挂在控车卡片头右侧） */
@Composable
internal fun ChannelPill(mode: String, onToggle: () -> Unit) {
    val ble = mode == "ble"
    Row(
        Modifier
            .clip(CircleShape)
            .background(
                if (ble) SxTokens.bleAccentSoft else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
            )
            .clickable { onToggle() }
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(5.dp).clip(CircleShape)
                .background(if (ble) SxTokens.bleAccent else SxTokens.brand)
        )
        Spacer(Modifier.size(5.dp))
        Text(
            if (ble) "蓝牙" else "云端",
            fontSize = 10.sp, fontWeight = FontWeight.Medium,
            color = if (ble) SxTokens.bleAccent else SxTokens.brand
        )
        Text(" ⇄", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
