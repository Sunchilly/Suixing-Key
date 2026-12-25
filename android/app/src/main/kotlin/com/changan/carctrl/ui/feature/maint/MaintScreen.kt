package com.changan.carctrl.ui.feature.maint

import com.changan.carctrl.ui.*
import com.changan.carctrl.ui.feature.status.*
import com.changan.carctrl.ui.feature.control.*
import com.changan.carctrl.ui.feature.photo.*
import com.changan.carctrl.ui.feature.trace.*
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
fun MaintPage() {
    val ctx = LocalContext.current
    val vm = remember {
        androidx.lifecycle.ViewModelProvider(ctx as androidx.activity.ComponentActivity)
            .get(MaintViewModel::class.java)
    }
    val ui by vm.state.collectAsState()
    val check = ui.check
    val maint = ui.maint
    val loading = ui.loading

    LaunchedEffect(Unit) { vm.start(ctx) }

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



