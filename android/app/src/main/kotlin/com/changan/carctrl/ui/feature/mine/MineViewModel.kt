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
}
