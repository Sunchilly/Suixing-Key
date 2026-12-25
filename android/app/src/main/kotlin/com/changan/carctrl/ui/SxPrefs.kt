package com.changan.carctrl.ui

import com.changan.carctrl.ui.*
import com.changan.carctrl.ui.feature.status.*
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


