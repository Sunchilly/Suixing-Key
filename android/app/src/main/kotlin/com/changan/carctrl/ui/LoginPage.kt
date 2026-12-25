package com.changan.carctrl.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
 * 与车况/控车/钥匙链路共用同一份登录态，不再经过任何网页。
 */
@Composable
fun LoginPage(onClose: () -> Unit, onLoggedIn: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf("sms") }          // sms / qr
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var tip by remember { mutableStateOf("") }
    var tipOk by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }

    var qrId by remember { mutableStateOf("") }
    var qrBmp by remember { mutableStateOf<Bitmap?>(null) }
    var qrHint by remember { mutableStateOf("正在获取二维码…") }
    var qrDone by remember { mutableStateOf(false) }

    // 后台跑一次 bridge 调用，异常统一转成 {ok:false}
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

    // 进入扫码页就取一次码
    LaunchedEffect(mode) { if (mode == "qr" && qrId.isEmpty()) startQr() }

    // 3 秒一轮轮询，authorized 后换 token 收尾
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
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("关闭", fontSize = 13.sp, color = SxTokens.brand,
                    modifier = Modifier.clickable { onClose() })
                Spacer(Modifier.weight(1f))
                Text("登录", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Text("登录随行", fontSize = 26.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(4.dp))
            Text("登录态与本机车况、控车、钥匙共用一个账号", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SxChip("短信验证码", selected = mode == "sms") { mode = "sms" }
                SxChip("扫码登录", selected = mode == "qr") { mode = "qr" }
            }
            Spacer(Modifier.height(14.dp))

            if (mode == "sms") {
                SxCard {
                    SxSectionTitle("手机号")
                    Spacer(Modifier.height(8.dp))
                    SxField(phone, "11 位手机号", KeyboardType.Phone) {
                        phone = it.filter { c -> c.isDigit() }.take(11)
                    }
                    Spacer(Modifier.height(14.dp))
                    SxSectionTitle("验证码")
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            SxField(code, "6 位验证码", KeyboardType.Number) {
                                code = it.filter { c -> c.isDigit() }.take(6)
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        val canSend = !busy && countdown == 0 && phone.length == 11
                        Text(
                            if (countdown > 0) "${countdown}s" else "获取验证码",
                            fontSize = 12.sp,
                            color = if (canSend) SxTokens.brand else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(SxTokens.radiusSmall))
                                .clickable(enabled = canSend) {
                                    scope.launch {
                                        busy = true
                                        val r = call("sendCode", JSONObject().put("phone", phone))
                                        busy = false
                                        if (r.optInt("code", -1) == 0) {
                                            countdown = 60
                                            say("验证码已发送", true)
                                        } else {
                                            say("发送失败：" + jstr(r, "msg", "message", "error"))
                                        }
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    SxPrimaryBtn(
                        text = if (busy) "请稍候…" else "登录",
                        enabled = !busy && phone.length == 11 && code.length >= 4
                    ) {
                        scope.launch {
                            busy = true
                            val r = call(
                                "loginAll",
                                JSONObject().put("phone", phone).put("code", code).put("prefer", "app2")
                            )
                            busy = false
                            if (r.optBoolean("ok")) {
                                say("登录成功", true)
                                onLoggedIn()
                            } else {
                                say(jstr(r, "msg", "error").ifEmpty { "登录失败，请重试" })
                            }
                        }
                    }
                }
            } else {
                SxCard {
                    SxSectionTitle("扫码登录", "开放平台二维码授权")
                    Spacer(Modifier.height(12.dp))
                    Box(
                        Modifier.fillMaxWidth().height(232.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = qrBmp
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "登录二维码",
                                modifier = Modifier.size(210.dp).clip(RoundedCornerShape(SxTokens.radiusInner))
                                    .background(Color.White)
                                    .padding(6.dp)
                            )
                        } else {
                            Text(qrHint, fontSize = 12.sp, textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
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
            Spacer(Modifier.height(24.dp))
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