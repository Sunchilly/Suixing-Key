package com.changan.carctrl.ui.feature.trace

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.changan.carctrl.ui.CarApi
import com.changan.carctrl.ui.jnum
import com.changan.carctrl.ui.jstr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/** 轨迹页数据：接口一次返回全部历史行程，按日期筛选是纯界面行为。 */
data class TraceUiState(
    val all: List<JSONObject> = emptyList(),
    val points: List<Pair<Double, Double>> = emptyList(),
    val loading: Boolean = true,
    val err: String = "",
)

class TraceViewModel : ViewModel() {

    private val _state = MutableStateFlow(TraceUiState())
    val state: StateFlow<TraceUiState> = _state.asStateFlow()

    private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        reload(ctx)
    }

    fun reload(ctx: Context) {
        val app = ctx.applicationContext
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, err = "", points = emptyList())
            val r = CarApi.trajectory(app, "")

            val pts = mutableListOf<Pair<Double, Double>>()
            r.optJSONArray("points")?.let { parr ->
                for (i in 0 until parr.length()) {
                    val p = parr.optJSONObject(i) ?: continue
                    val lng = jnum(p, "lng", "lon", "longitude")
                    val lat = jnum(p, "lat", "latitude")
                    if (lng != null && lat != null) pts.add(lng to lat)
                }
            }

            val rows = mutableListOf<JSONObject>()
            (r.optJSONArray("data") ?: r.optJSONArray("list"))?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { rows.add(it) }
            }

            val err = if (rows.isEmpty() && pts.isEmpty()) {
                jstr(r, "msg", "error").ifEmpty { "暂无轨迹记录" }
            } else ""

            _state.value = TraceUiState(all = rows, points = pts, loading = false, err = err)
        }
    }
}
