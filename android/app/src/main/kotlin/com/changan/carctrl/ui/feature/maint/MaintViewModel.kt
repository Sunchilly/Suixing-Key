package com.changan.carctrl.ui.feature.maint

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.changan.carctrl.ui.CarApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/** 维保页数据：官方体检 + 保养信息，两个接口各出一份 JSON。 */
data class MaintUiState(
    val check: JSONObject? = null,
    val maint: JSONObject? = null,
    val loading: Boolean = true,
)

class MaintViewModel : ViewModel() {

    private val _state = MutableStateFlow(MaintUiState())
    val state: StateFlow<MaintUiState> = _state.asStateFlow()

    private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        reload(ctx)
    }

    fun reload(ctx: Context) {
        val app = ctx.applicationContext
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true)
            val m = CarApi.maint(app)
            val c = CarApi.carcheck(app)
            _state.value = MaintUiState(check = c, maint = m, loading = false)
        }
    }
}
