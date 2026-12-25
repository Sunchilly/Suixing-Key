package com.changan.carctrl.ui.feature.photo

import com.changan.carctrl.ui.*
import com.changan.carctrl.ui.feature.status.*
import com.changan.carctrl.ui.feature.control.*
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

/** 缩略图候选：媒体 CDN 的签名 URL 一旦改了 query 就可能 403，
 *  所以先试「原样」，再试压过质量/缩放的（省流量），都失败再退回原始串 */
internal fun photoThumbs(o: JSONObject): List<String> {
    val raw = o.optString("thumbnail", "").ifEmpty { o.optString("url", "") }
    if (raw.isEmpty()) return emptyList()
    val https = if (raw.startsWith("http:")) "https:" + raw.removePrefix("http:") else raw
    val light = https
        .replace(Regex("quality=\\d+(\\.\\d+)?"), "quality=0.6")
        .replace(Regex("scale=\\d+(\\.\\d+)?"), "scale=0.4")
    return listOf(https, light, raw).distinct()
}

internal fun photoFull(o: JSONObject): String {
    val u = o.optString("url", "").ifEmpty { o.optString("thumbnail", "") }
    return if (u.startsWith("http:")) "https:" + u.removePrefix("http:") else u
}

/** 从文件名 `_F_123` 这类标记判方向：F 前 / D 左 / R 后 / P 右，没有就是车内 */
internal fun photoDir(o: JSONObject): String {
    val n = o.optString("name", "")
    val m = Regex("_([FDRP])_\\d+").find(n.uppercase()) ?: return "车内"
    return when (m.groupValues[1]) {
        "F" -> "前视"; "D" -> "左视"; "R" -> "后视"; "P" -> "右视"; else -> "车内"
    }
}

@Composable
internal fun NetImage(urls: List<String>, modifier: Modifier) {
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
internal fun isOutsidePhoto(o: JSONObject): Boolean =
    Regex("_([FDRP])_\\d+").containsMatchIn(o.optString("name", "").uppercase())

@Composable
internal fun PhotoAlbum(ctx: Context, onClose: () -> Unit) {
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
internal fun PhotoCell(o: JSONObject, modifier: Modifier, onClick: (JSONObject) -> Unit) {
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
internal fun PhotoSlot(modifier: Modifier) {
    Box(
        modifier.aspectRatio(4f / 3f)
            .clip(RoundedCornerShape(SxTokens.radiusInner))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
        contentAlignment = Alignment.Center
    ) { Text("未拍", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
internal fun AlbumTab(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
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


