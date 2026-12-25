package com.changan.carctrl.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.changan.carctrl.ApiBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 原生登录页：短信验证码与扫码两条路，接口全部走 ApiBridge.dispatch，
 * 与车况/控车/钥匙链路共用同一份登录态。
 *
 * 版式与主界面同一套语言：冷白底、22dp 大卡、品牌蓝单色强调、标题—说明—表单三级信息。
 * 手机号一栏明确写出「已注册引力域的号码」，首次登录必须勾选协议才能继续，
 * 协议里写清独立开发、非官方、自担风险与开源许可。
 */
@Composable
fun LoginPage(onClose: () -> Unit, onLoggedIn: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("carctrl", android.content.Context.MODE_PRIVATE) }

    var mode by remember { mutableStateOf("sms") }          // sms / qr
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var tip by remember { mutableStateOf("") }
    var tipOk by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var agreed by remember { mutableStateOf(prefs.getBoolean("login_agreed", false)) }
    var showLegal by remember { mutableStateOf(false) }

    var qrId by remember { mutableStateOf("") }
    var qrBmp by remember { mutableStateOf<Bitmap?>(null) }
    var qrHint by remember { mutableStateOf("正在获取二维码…") }
    var qrDone by remember { mutableStateOf(false) }

    suspend fun call(name: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        try {
            JSONObject(ApiBridge(ctx).dispatch(name, body))
        } catch (t: Throwable) {
            JSONObject().put("ok", false).put("error", t.message ?: "调用失败")
        }
    }

    fun say(msg: String, ok: Boolean = false) { tip = msg; tipOk = ok }

    fun startQr() {
        qrBmp = null
        qrId = ""
        qrDone = false
        qrHint = "正在获取二维码…"
        scope.launch {
            val r = call("qrStart", JSONObject())
            if (r.optBoolean("ok")) {
                qrId = r.optString("qrcodeId")
                qrBmp = decodeQr(r.optString("image"))
                qrHint = "用引力域扫一扫，扫码后在手机上确认"
            } else {
                qrHint = "二维码获取失败：" + jstr(r, "error", "msg")
            }
        }
    }

    LaunchedEffect(countdown) {
        if (countdown > 0) { delay(1000); countdown -= 1 }
    }

    LaunchedEffect(mode) { if (mode == "qr" && qrId.isEmpty()) startQr() }

    LaunchedEffect(qrId) {
        if (qrId.isEmpty()) return@LaunchedEffect
        while (!qrDone) {
            delay(3000)
            val r = call("qrPoll", JSONObject().put("id", qrId))
            when (r.optString("state")) {
                "authorized" -> {
                    qrDone = true
                    qrHint = "已确认，正在登录…"
                    val t = call("qrToken", JSONObject().put("code", r.optString("code")))
                    if (t.optBoolean("ok")) {
                        prefs.edit().putBoolean("login_agreed", true).apply()
                        onLoggedIn()
                    } else {
                        qrDone = false
                        qrHint = "换取登录态失败：" + jstr(t, "error", "msg")
                    }
                }
                "scanned" -> qrHint = "已扫码，请在手机上确认"
                else -> qrHint = "用引力域扫一扫，扫码后在手机上确认"
            }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            // 顶部：圆形返回 + 右侧说明，不用文字链，和卡片控件的圆角体系统一
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .clickable { onClose() },
                    contentAlignment = Alignment.Center
                ) { Text("←", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface) }
                Spacer(Modifier.weight(1f))
                Text("独立开发 · 非官方客户端", fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(26.dp))

            // 品牌位：一枚圆角徽标代替图片，保持单色克制
            Box(
                Modifier.size(54.dp).clip(RoundedCornerShape(SxTokens.radiusInner))
                    .background(SxTokens.brand.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) { Text("行", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = SxTokens.brand) }

            Spacer(Modifier.height(16.dp))
            Text("登录随行", fontSize = 27.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(7.dp))
            Text(
                "用已在「长安引力域」注册并绑定车辆的手机号登录。车况、控车、蓝牙钥匙共用这一个账号，登录一次即可。",
                fontSize = 12.5.sp, lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(22.dp))

            // 分段控件：浅底容器 + 选中白块
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(SxTokens.radiusInner))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf("sms" to "短信验证码", "qr" to "扫码登录").forEach { (k, label) ->
                    val on = mode == k
                    Box(
                        Modifier.weight(1f).height(36.dp)
                            .clip(RoundedCornerShape(SxTokens.radiusSmall))
                            .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                            .clickable { mode = k },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, fontSize = 13.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            if (mode == "sms") {
                SxCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { SxSectionTitle("手机号") }
                        Text("需为引力域注册号码", fontSize = 11.sp, maxLines = 1,
                            softWrap = false,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(9.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.height(46.dp).clip(RoundedCornerShape(SxTokens.radiusInner))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) { Text("+86", fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f)) {
                            SxField(phone, "11 位手机号", KeyboardType.Phone) {
                                phone = it.filter { c -> c.isDigit() }.take(11)
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    SxSectionTitle("验证码")
                    Spacer(Modifier.height(9.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            SxField(code, "6 位短信验证码", KeyboardType.Number) {
                                code = it.filter { c -> c.isDigit() }.take(6)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        val canSend = !busy && countdown == 0 && phone.length == 11
                        Box(
                            Modifier.height(46.dp).clip(RoundedCornerShape(SxTokens.radiusInner))
                                .background(
                                    if (canSend) SxTokens.brand.copy(alpha = 0.12f)
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                )
                                .clickable(enabled = canSend) {
                                    scope.launch {
                                        busy = true
                                        val r = call("sendCode", JSONObject().put("phone", phone))
                                        busy = false
                                        if (r.optInt("code", -1) == 0) {
                                            countdown = 60
                                            say("验证码已发送，请注意查收", true)
                                        } else {
                                            say("发送失败：" + jstr(r, "msg", "message", "error"))
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (countdown > 0) "${countdown}s 后重发" else "获取验证码",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (canSend) SxTokens.brand else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    SxPrimaryBtn(
                        text = if (busy) "正在登录…" else "登录",
                        enabled = !busy && phone.length == 11 && code.length >= 4 && agreed
                    ) {
                        if (!agreed) { say("请先阅读并同意《用户协议与免责声明》"); return@SxPrimaryBtn }
                        scope.launch {
                            busy = true
                            val r = call(
                                "loginAll",
                                JSONObject().put("phone", phone).put("code", code).put("prefer", "app2")
                            )
                            busy = false
                            if (r.optBoolean("ok")) {
                                prefs.edit().putBoolean("login_agreed", true).apply()
                                say("登录成功", true)
                                onLoggedIn()
                            } else {
                                say(jstr(r, "msg", "error").ifEmpty { "登录失败，请检查号码与验证码" })
                            }
                        }
                    }
                }
            } else {
                SxCard {
                    SxSectionTitle("扫码登录", "引力域 App 授权")
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(216.dp).clip(RoundedCornerShape(SxTokens.radiusInner))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                            contentAlignment = Alignment.Center
                        ) {
                            val bmp = qrBmp
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "登录二维码",
                                    modifier = Modifier.size(190.dp).padding(6.dp)
                                )
                            } else {
                                Text(qrHint, fontSize = 12.sp, textAlign = TextAlign.Center,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 24.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(qrHint, fontSize = 12.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    SxPrimaryBtn(text = "刷新二维码", enabled = true) { startQr() }
                }
            }

            if (tip.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(tip, fontSize = 12.sp,
                    color = if (tipOk) SxTokens.ok else SxTokens.statusAccent,
                    modifier = Modifier.padding(horizontal = 4.dp))
            }

            Spacer(Modifier.height(16.dp))

            // 协议：圆形勾选，未勾选时登录按钮保持不可用
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(19.dp).clip(CircleShape)
                        .background(if (agreed) SxTokens.brand else Color.Transparent)
                        .border(1.2.dp, if (agreed) SxTokens.brand else MaterialTheme.colorScheme.onSurfaceVariant
                            .copy(alpha = 0.4f), CircleShape)
                        .clickable { agreed = !agreed },
                    contentAlignment = Alignment.Center
                ) { if (agreed) Text("✓", fontSize = 11.sp, color = Color.White) }
                Spacer(Modifier.width(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("我已阅读并同意", fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("《用户协议与免责声明》", fontSize = 11.5.sp, color = SxTokens.brand,
                        modifier = Modifier.clickable { showLegal = true })
                }
            }

            Spacer(Modifier.height(22.dp))

            Text(
                "本应用由个人独立开发与维护，与长安汽车及其关联公司无隶属、合作或授权关系。\n" +
                    "仅用于自有车辆的日常查看与控车，源码以开源许可公开，请勿用于商业用途或再分发。",
                fontSize = 10.5.sp, lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
            )
            Spacer(Modifier.height(28.dp))
        }

        if (showLegal) {
            LegalPage(onClose = { showLegal = false })
        }
    }
}

private fun decodeQr(b64: String): Bitmap? = try {
    if (b64.isEmpty()) null
    else {
        val bytes = Base64.decode(b64, Base64.NO_WRAP)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
} catch (t: Throwable) {
    null
}

/** 与设计规范一致的单行输入框：浅底、无描边、内侧圆角 */
@Composable
private fun SxField(value: String, placeholder: String, keyboard: KeyboardType, onChange: (String) -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(46.dp)
            .clip(RoundedCornerShape(SxTokens.radiusInner))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text(placeholder, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(
                fontSize = 15.sp, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            ),
            cursorBrush = SolidColor(SxTokens.brand),
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun SxPrimaryBtn(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(48.dp)
            .clip(RoundedCornerShape(SxTokens.radiusInner))
            .background(if (enabled) SxTokens.brand else SxTokens.brand.copy(alpha = 0.28f))
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}
