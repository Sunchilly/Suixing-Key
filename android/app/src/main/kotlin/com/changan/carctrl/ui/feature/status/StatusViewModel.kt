package com.changan.carctrl.ui.feature.status

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.changan.carctrl.ui.CarData
import com.changan.carctrl.ui.CarModel
import com.changan.carctrl.ui.CarModels
import com.changan.carctrl.ui.CarSnapshot
import com.changan.carctrl.ui.SxPrefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 车况页状态：车况数据只从这里出，界面只读。
 * 界面自己只管「车漆选择 / 3D 视图句柄」这类纯显示态。
 */
data class StatusUiState(
    val snap: CarSnapshot? = null,
    val loading: Boolean = true,
    val model: CarModel? = null,
)

class StatusViewModel : ViewModel() {

    private val _state = MutableStateFlow(StatusUiState())
    val state: StateFlow<StatusUiState> = _state.asStateFlow()

    private var loop: Job? = null

    /** 进入页面时调用；内部只起一条轮询，重复调用不会叠加。 */
    fun start(ctx: Context, intervalMs: Long = 60_000L) {
        if (loop?.isActive == true) return
        val app = ctx.applicationContext
        if (_state.value.model == null) {
            _state.value = _state.value.copy(model = CarModels.selected(app))
        }
        loop = viewModelScope.launch {
            while (true) {
                _state.value = _state.value.copy(loading = true)
                load(app)
                delay(intervalMs)
            }
        }
    }

    /** 下发指令成功后立即拉一次，界面不必自己再调数据源。 */
    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        viewModelScope.launch { load(app) }
    }

    private suspend fun load(ctx: Context) {
        val r = CarData.load(ctx)
        var m = _state.value.model ?: CarModels.selected(ctx)
        // 车型按 VIN 自动定一次；车牌由云端下发，只做本地缓存
        if (r.vin.isNotEmpty() || r.confCode.isNotEmpty()) {
            m = CarModels.autoPick(ctx, r.vin, r.confCode)
        }
        if (!r.plate.isNullOrEmpty()) SxPrefs.setPlate(ctx, r.plate)
        _state.value = _state.value.copy(snap = r, loading = false, model = m)
    }
}
