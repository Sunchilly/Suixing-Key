package com.changan.carctrl.ui.feature.control

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.changan.carctrl.ui.CarApi
import com.changan.carctrl.ui.jstr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 控车页里「跟车/云端有关的状态」：钥匙是否开通、蓝牙说明、无感开关、已绑定车机地址。
 * 正在下发的按钮高亮属于纯交互态，留在界面层，不进这里。
 */
data class ControlUiState(
    val busy: String = "",
    val bleOn: Boolean = false,
    val bleText: String = "未开通",
    val autoUnlock: Boolean = false,
    val autoLock: Boolean = false,
    val macBound: String = "",
)

class ControlViewModel : ViewModel() {

    private val _state = MutableStateFlow(ControlUiState())
    val state: StateFlow<ControlUiState> = _state.asStateFlow()

    private var started = false

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        viewModelScope.launch {
            // 进控车页先把蓝牙运行时权限要到，没有它扫描和直连都会被系统按掉
            CarApi.blePerm(app)
            val st = CarApi.bleStatus(app)
            val on = st.optBoolean("hasKey", false) || st.optBoolean("ready", false)
            var text = jstr(st, "permissionMsg", "msg", "message")
                .ifEmpty { if (on) "数字钥匙已安装，可直接蓝牙控车" else "未开通，点右侧向云端申请" }
            var mac = jstr(st, "vehicleMac")
            if (mac.isEmpty()) mac = jstr(CarApi.blePairedDevices(app), "bound")
            _state.value = ControlUiState(
                bleOn = on,
                bleText = text,
                autoUnlock = st.optBoolean("autoNear", false),
                autoLock = st.optBoolean("autoLock", false),
                macBound = mac,
            )
        }
    }

    fun setBusy(cmd: String) = _state.update { it.copy(busy = cmd) }

    /** 钥匙下发成功后只需把状态点亮，不用再跑一遍完整探测。 */
    fun markProvisioned() = _state.update { it.copy(bleOn = true) }

    /** 绑定 / 清除 / 取消之后都重新读一次真实状态，避免界面停在旧地址上。 */
    fun refreshMac(ctx: Context) {
        val app = ctx.applicationContext
        viewModelScope.launch {
            val mac = jstr(CarApi.bleStatus(app), "vehicleMac")
            _state.update { it.copy(macBound = mac) }
        }
    }

    suspend fun setAutoUnlock(ctx: Context, on: Boolean): Boolean {
        _state.update { it.copy(autoUnlock = on) }
        val r = CarApi.setAutoUnlock(ctx.applicationContext, on)
        return r.optBoolean("ok", true)
    }

    suspend fun setAutoLock(ctx: Context, on: Boolean): Boolean {
        _state.update { it.copy(autoLock = on) }
        val r = CarApi.setAutoLock(ctx.applicationContext, on)
        return r.optBoolean("ok", true)
    }
}
