package com.changan.carctrl.ui.feature.trace

import com.changan.carctrl.ui.*
import com.changan.carctrl.ui.feature.status.*
import com.changan.carctrl.ui.feature.control.*
import com.changan.carctrl.ui.feature.photo.*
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
fun TracePage() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val days = remember { listOf("今天", "昨天", "近 7 天", "全部") }
    var sel by remember { mutableStateOf(0) }
    val vm = remember {
        androidx.lifecycle.ViewModelProvider(ctx as androidx.activity.ComponentActivity)
            .get(TraceViewModel::class.java)
    }
    val ui by vm.state.collectAsState()
    val all = ui.all
    val points = ui.points
    val loading = ui.loading
    val err = ui.err


    LaunchedEffect(Unit) { vm.start(ctx) }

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

internal fun chkLabel(s: String): String = when (s.lowercase()) {
    "normal" -> "正常"; "risk", "warning" -> "风险"; "fault", "error" -> "故障"; else -> "--"
}

@Composable
internal fun chkColor(s: String): Color = when (s.lowercase()) {
    "fault", "error" -> SxTokens.statusAccent
    "risk", "warning" -> SxTokens.warn
    "normal" -> SxTokens.ok
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}



