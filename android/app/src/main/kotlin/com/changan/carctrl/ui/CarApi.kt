package com.changan.carctrl.ui

import android.content.Context
import com.changan.carctrl.ApiBridge
import org.json.JSONObject

/**
 * 业务桥：Compose 页统一走这里，底层是 ApiBridge.dispatch（与蓝牙、钥匙同一套接口），
 * 不另开网络通道，保证两版读数/控车结果一致。
 */
object CarApi {

    suspend fun call(ctx: Context, name: String, params: JSONObject = JSONObject()): JSONObject =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                JSONObject(ApiBridge(ctx).dispatch(name, params))
            } catch (e: Throwable) {
                JSONObject().put("ok", false).put("error", e.message ?: "调用异常")
            }
        }

    suspend fun status(ctx: Context): JSONObject = call(ctx, "statusSmart")

    /** 控车指令：与 web 版一致，pin 随指令一起带上（没设过就传空串，由云端决定是否要求） */
    suspend fun control(ctx: Context, cmd: String, params: JSONObject? = null): JSONObject {
        val req = JSONObject().put("cmd", cmd).put("pin", SxPrefs.pin(ctx))
        if (params != null) req.put("params", params)
        return call(ctx, "exec", req)
    }

    /**
     * 控制空调：按 OpenAir / CloseAir 指令规范下发
     * 开：{temperature, airTempSupplement:"0", airModel(0自动/1制冷/2制热/3通风), windPower(1..8)}
     * 关：{airStatus:0}
     */
    suspend fun air(ctx: Context, on: Boolean, temp: Int? = null, mode: Int = 0, wind: Int = 3): JSONObject {
        val p = JSONObject()
        if (on) {
            p.put("temperature", temp ?: 24)
            p.put("airTempSupplement", "0")
            p.put("airModel", mode)
            p.put("windPower", wind)
        } else {
            p.put("airStatus", 0)
        }
        return control(ctx, if (on) "OpenAir" else "CloseAir", p)
    }

    suspend fun setPin(ctx: Context, pin: String): JSONObject =
        call(ctx, "setPin", JSONObject().put("pin", pin))

    /**
     * 拍照这类「下发即算完成、结果要去相册看」的指令：
     * 云端偶尔要等很久（多次签名请求叠加），UI 不能一直挂着「下发中」，
     * 到点直接放行，按“可能已下发”提示，由用户在相册/车况里确认。
     */
    suspend fun controlSoft(ctx: Context, cmd: String, waitMs: Long = 25_000): JSONObject {
        val r = kotlinx.coroutines.withTimeoutOrNull(waitMs) { control(ctx, cmd) }
        return r ?: JSONObject().put("ok", true).put("timeout", true)
            .put("msg", "云端响应较慢，指令可能已下发，稍后进相册确认")
    }

    suspend fun photos(ctx: Context, page: Int = 0, size: Int = 40): JSONObject =
        call(ctx, "photos", JSONObject().put("pageIndex", page).put("pageSize", size))

    suspend fun bleExec(ctx: Context, cmd: String): JSONObject =
        call(ctx, "bleExec", JSONObject().put("cmd", cmd))

    suspend fun bleStatus(ctx: Context): JSONObject = call(ctx, "bleStatus")

    /** 缺蓝牙权限时直接拉起系统授权弹窗（扫描/连接是运行时权限，必须用户点同意）。 */
    suspend fun blePerm(ctx: Context): JSONObject = call(ctx, "blePerm")

    suspend fun bleProvision(ctx: Context): JSONObject = call(ctx, "bleEnsureKey", JSONObject().put("force", true))

    /** 车机广播的是未解析地址，真实地址靠自动搜索/系统配对表/手填绑定。 */
    suspend fun blePairedDevices(ctx: Context): JSONObject = call(ctx, "blePairedDevices")

    suspend fun bleBindMac(ctx: Context, mac: String): JSONObject =
        call(ctx, "bleBindMac", JSONObject().put("mac", mac))

    /** 按已绑定地址做一次自动搜索/建链验证（不发控车指令）。 */
    suspend fun bleAutoBind(ctx: Context): JSONObject = call(ctx, "bleAutoBind")

    /** 手动搜索附近车机一次（只扫描列候选，不发指令、不自动绑定）。 */
    suspend fun bleScanOnce(ctx: Context): JSONObject = call(ctx, "bleScanOnce")

    /** 清除已绑定车机地址（绑错了用它恢复）。 */
    suspend fun bleClearMac(ctx: Context): JSONObject = call(ctx, "bleClearMac")

    /** 从本账号云端车辆/钥匙接口里找车机 BLE MAC 候选（找不到返回空）。 */
    suspend fun bleCloudProbe(ctx: Context): JSONObject = call(ctx, "bleCloudProbe")

    suspend fun setAutoUnlock(ctx: Context, on: Boolean): JSONObject =
        call(ctx, "bleAutoUnlock", JSONObject().put("enable", on))

    suspend fun setAutoLock(ctx: Context, on: Boolean): JSONObject =
        call(ctx, "bleAutoLock", JSONObject().put("enable", on))

    suspend fun setCtrlMode(ctx: Context, mode: String): JSONObject =
        call(ctx, "bleSetMode", JSONObject().put("mode", mode))

    /** 后台保活状态：是否已加入电池优化白名单（Doze/省电策略下会不会被冻结）。 */
    suspend fun powerStatus(ctx: Context): JSONObject = call(ctx, "blePowerOpt")

    /** 应用内自助加白：拉起系统「允许后台运行」弹窗，不用连电脑。 */
    suspend fun powerRequest(ctx: Context): JSONObject = call(ctx, "blePowerOptRequest")

    /** 冷启动时只问一次，避免反复弹窗。 */
    suspend fun powerAskOnce(ctx: Context): JSONObject = call(ctx, "blePowerOptOnce")

    /** 打开系统「自启动 / 后台运行」管理页（厂商差异大，统一给引导）。 */
    suspend fun openAutoStart(ctx: Context): JSONObject = call(ctx, "openAutoStart")

    suspend fun trajectory(ctx: Context, date: String): JSONObject =
        call(ctx, "trajectory", JSONObject().put("date", date))

    suspend fun maint(ctx: Context): JSONObject = call(ctx, "maintInfo")

    suspend fun carcheck(ctx: Context): JSONObject = call(ctx, "carcheck")

    suspend fun cars(ctx: Context): JSONObject = call(ctx, "cars")

    suspend fun appInfo(ctx: Context): JSONObject = call(ctx, "appInfo")

    suspend fun tokenInfo(ctx: Context): JSONObject = call(ctx, "oaTokenInfo")

    suspend fun repairUid(ctx: Context): JSONObject = call(ctx, "oaRepairUid")

    suspend fun logout(ctx: Context): JSONObject = call(ctx, "logout")
}

/** 车型映射：与 web/index.html 的 CAR_MODELS 一一对应（含无可视模型的欧尚 A800） */
data class CarModel(val key: String, val code: String, val file: String?, val name: String, val power: String) {
    val powerLabel: String
        get() = when (power) {
            "phev" -> "插电混动"
            "hev" -> "油电混动"
            "ev" -> "纯电"
            else -> "燃油"
        }
}

object CarModels {
    val all = listOf(
        CarModel("c211", "C211", "C211.glb", "逸动 / UNI 轿车", "fuel"),
        CarModel("c281", "C281", "C281.glb", "UNI-V", "fuel"),
        CarModel("c281_p", "C281 P", "C281_P.glb", "UNI-V iDD", "phev"),
        CarModel("c589", "C589", "C589.glb", "逸动 PLUS", "fuel"),
        CarModel("cd569", "CD569", "CD569.glb", "UNI-K", "fuel"),
        CarModel("s202", "S202", "S202.glb", "CS75 PLUS", "fuel"),
        CarModel("s203", "S203", "S203.glb", "CS55 PLUS", "fuel"),
        CarModel("s311", "S311", "S311.glb", "CS35 PLUS", "fuel"),
        CarModel("s311_p", "S311 P", "S311_P.glb", "CS35 PLUS 混动", "phev"),
        CarModel("s311mca", "S311MCA", "S311MCA.glb", "CS35 PLUS 改款", "fuel"),
        CarModel("v301", "V301", null, "欧尚 A800", "fuel")
    )

    fun byKey(key: String?): CarModel = all.firstOrNull { it.key == key } ?: all[1]

    /** 按云端 VIN/车型码猜一次默认车模，猜不到就 UNI-V */
    fun guess(vin: String?, modelCode: String?): CarModel {
        val src = ((modelCode ?: "") + " " + (vin ?: "")).uppercase()
        val hit = all.firstOrNull { it.file != null && it.code.replace(" ", "").isNotEmpty() && src.contains(it.code.replace(" ", "")) }
        return hit ?: all[1]
    }

    private const val SP = "sx_native_ui"

    fun selected(ctx: Context): CarModel {
        val sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)
        return byKey(sp.getString("car_model", null))
    }

    fun select(ctx: Context, m: CarModel) {
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putString("car_model", m.key).apply()
    }

    /** 首次拿到车况时按 VIN / 车型码自动定一次车型，之后不再覆盖（用户不需要手选） */
    fun autoPick(ctx: Context, vin: String?, confCode: String?): CarModel {
        val sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)
        val cur = sp.getString("car_model", null)
        if (cur != null) return byKey(cur)
        val m = guess(vin, confCode)
        sp.edit().putString("car_model", m.key).apply()
        return m
    }
}
