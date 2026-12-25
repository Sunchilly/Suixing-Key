package com.changan.carctrl.ui.feature.mine

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.changan.carctrl.ui.CarApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/** 我的页里跟账号有关的数据；车型 / 车漆是本地显示偏好，留在界面层。 */
data class MineUiState(
    val info: JSONObject? = null,
    val app: JSONObject? = null,
)

class MineViewModel : ViewModel() {

    private val _state = MutableStateFlow(MineUiState())
    val state: StateFlow<MineUiState> = _state.asStateFlow()

    private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        reload(ctx)
    }

    /** 登录 / 退出登录之后都调它，保证界面上的账号态跟着变。 */
    fun reload(ctx: Context) {
        val app = ctx.applicationContext
        viewModelScope.launch {
            val i = CarApi.tokenInfo(app)
            val a = CarApi.appInfo(app)
            _state.value = MineUiState(info = i, app = a)
        }
    }

    /**
     * 账号 id 可能没跟着登录一起下发（登录响应里没有这个字段时就是空的）。
     * 补一次：从云端车辆列表里取用户标识写回本地，再刷新界面，避免我的页一直显示占位符。
     */
    fun ensureUid(ctx: Context) {
        val cur = _state.value.info
        if (cur != null && cur.optString("uid").isNotEmpty()) return
        val app = ctx.applicationContext
        viewModelScope.launch {
            val i = CarApi.tokenInfo(app)
            if (i.optString("uid").isEmpty() && i.optBoolean("hasToken", false)) {
                CarApi.repairUid(app)
            }
            _state.value = MineUiState(info = CarApi.tokenInfo(app), app = CarApi.appInfo(app))
        }
    }
}
