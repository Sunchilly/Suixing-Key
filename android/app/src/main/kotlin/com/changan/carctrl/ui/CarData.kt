package com.changan.carctrl.ui

import android.content.Context
import com.changan.carctrl.CarState
import org.json.JSONObject

/**
 * 车况快照：字段口径与 web/index.html 的 numFirst/pickStr 取值顺序保持一致，
 * 避免原生页与 WebView 页读出不同数字。
 */
data class CarSnapshot(
    val fuelLiters: Double? = null,
    val rangeKm: Double? = null,
    val mileageKm: Double? = null,
    val avgFuel: Double? = null,
    val avgElec: Double? = null,
    val soc: Double? = null,
    val evRangeKm: Double? = null,
    val totalRangeKm: Double? = null,
    /** 充电：chargeOn 为 null 表示车端/云端没给这个字段（燃油车），界面就不显示这一行 */
    val chargeOn: Boolean? = null,
    val chargeGunIn: Boolean = false,
    val chargeLeftMin: Double? = null,
    val locked: Boolean = false,
    val engineLabel: String = "无法判定",
    val doorsOpen: List<String> = emptyList(),
    val windowsOpen: List<String> = emptyList(),
    val trunkOpen: Boolean = false,
    val hoodOpen: Boolean = false,
    val tires: List<Tire> = emptyList(),
    val acOn: Boolean? = null,
    val acSetTemp: Double? = null,
    val inTemp: Double? = null,
    val outTemp: Double? = null,
    val plate: String = "",
    val fuelPct: Double? = null,
    val fuelFullKm: Double? = null,
    val vin: String = "",
    val confCode: String = "",
    val updatedAt: String = "",
    val error: String? = null
) {
    val tireWarn: Int get() = tires.count { it.warn }
}

data class Tire(val pos: String, val label: String, val kpa: Double?, val warn: Boolean)

object CarData {

    suspend fun load(ctx: Context): CarSnapshot {
        val root = CarApi.status(ctx)
        if (!root.optBoolean("ok", false)) {
            val msg = root.optString("error", "").ifEmpty {
                if (root.optBoolean("authExpired", false)) "登录已过期，请先在「我的」扫码登录" else "车况获取失败"
            }
            return CarSnapshot(error = msg)
        }
        val car = root.optJSONObject("carStatus")
        if (car == null || car.length() == 0) return CarSnapshot(error = "云端未返回车况")
        // 车牌：carStatus 不带，走官方车辆列表 cars（plateNumber），按 carId 对齐
        val plate = str(car, "license", "plateNumber").ifEmpty {
            plateFromCars(ctx, str(car, "carId"))
        }

        val doors = listOf(
            "driverDoor" to "主驾", "passengerDoor" to "副驾",
            "leftRearDoor" to "左后", "rightRearDoor" to "右后"
        ).filter { (k, _) -> num(car, k) == 1.0 }.map { it.second }

        val windows = listOf(
            listOf("diverWindow", "driverWindow") to "主驾",
            listOf("passengerWindow") to "副驾",
            listOf("leftRearWindow") to "左后",
            listOf("rightRearWindow") to "右后"
        ).filter { (ks, _) -> ks.any { k -> num(car, k) == 1.0 } }.map { it.second }

        val tires = listOf(
            listOf("lfTyrePressure", "lfPressureWarning") to ("lf" to "左前"),
            listOf("rfTyrePressure", "rfPressureWarning") to ("rf" to "右前"),
            listOf("lrTyrePressure", "lrPressureWarning") to ("lr" to "左后"),
            listOf("rrTyrePressure", "rrPressureWarning") to ("rr" to "右后")
        ).map { (ks, name) ->
            val kpa = num(car, ks[0])
            val warnFlag = num(car, ks.getOrElse(1) { "" }) == 1.0
            val bad = kpa != null && (kpa < 180 || kpa > 290)
            Tire(name.first, name.second, kpa, warnFlag || bad)
        }

        val acRaw = num(car, "airStatus")
        val fuel = numFirst(car, "fuelLeftover", "fuelLiter")
        val range = numFirst(car, "remainedOilMile", "range", "remainingRange", "driveRange")
        // 满油续航 = 当前续航 ÷ 油量百分比；油量百分比 = 剩余升数 ÷ 油箱容量
        val tank = SxPrefs.tank(ctx).toDouble().takeIf { it in 20.0..150.0 } ?: 50.0
        val pct = fuel?.let { (it / tank * 100).coerceIn(0.0, 100.0) }
        val full = if (pct != null && pct > 3 && range != null) range / (pct / 100) else null

        // 充电状态：字段存在才认，燃油车没有这些键就不显示
        val chgRaw = numFirst(
            car, "chargeStatus", "chargerStatus", "batteryChargeStatus",
            "ChargeStatus", "BatteryChargeStatus"
        )
        val chgOn = chgRaw?.let { it == 1.0 || it == 2.0 }
        val gunRaw = numFirst(
            car, "chargingGunConnectionState", "acChargeGunConnectionState", "dcChargeGunConnectionState",
            "ACchargeGunStatus", "DCchargeGunStatus", "chargeGunStatus"
        )
        val gunIn = gunRaw?.let { it == 1.0 || it == 2.0 } == true
        val chgMin = numFirst(car, "chargDeltMins", "chargeTime", "remainingChargeTime", "remainChargeTime")

        return CarSnapshot(
            fuelLiters = fuel,
            rangeKm = range,
            mileageKm = numFirst(car, "totalOdometer", "mileage", "totalMileage", "odometer"),
            avgFuel = numFirst(car, "fuelConsumption100km"),
            avgElec = numFirst(
                car, "powerConsumption100km", "avgPowerConsumption", "hundredPowerConsume",
                "elecConsumption100km", "evConsumption100km", "powerConsume100km", "avgElecConsume"
            ),
            soc = numFirst(car, "soc", "batterySoc", "powerPercent", "electricalPercent"),
            evRangeKm = numFirst(car, "pureElectricRange", "evRange", "remainElectricMile", "electricRange"),
            totalRangeKm = numFirst(car, "totalRange", "oilElectricTotalRange"),
            chargeOn = chgOn,
            chargeGunIn = gunIn,
            chargeLeftMin = chgMin,
            locked = CarState.locked(car),
            engineLabel = CarState.engineLabel(car),
            doorsOpen = doors,
            windowsOpen = windows,
            trunkOpen = num(car, "trunk") == 1.0,
            hoodOpen = num(car, "hood") == 1.0,
            tires = tires,
            acOn = acRaw?.let { it == 1.0 },
            acSetTemp = num(car, "airConditioningSetTemperature"),
            inTemp = numFirst(car, "inAirTemperature", "vehicleTemperature", "insideTemperature", "inTemp"),
            outTemp = numFirst(car, "environmentalTemp", "outsideTemperature", "outTemp"),
            plate = plate,
            fuelPct = pct,
            fuelFullKm = full,
            vin = str(car, "vin"),
            confCode = str(car, "seriesCode", "confCode", "confId"),
            updatedAt = str(car, "checkTime", "deviceTime", "terminalTime").let {
                if (it.length >= 16) it.substring(11, 16) else ""
            }
        )
    }

    /** 车牌来自官方车辆列表接口（cars.data[].plateNumber），按 carId 对齐，取不到就用第一辆 */
    private suspend fun plateFromCars(ctx: Context, carId: String): String = runCatching {
        val arr = CarApi.cars(ctx).optJSONArray("data") ?: return@runCatching ""
        var fallback = ""
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val p = o.optString("plateNumber", "").trim()
            if (p.isEmpty()) continue
            if (fallback.isEmpty()) fallback = p
            if (carId.isNotEmpty() && carId == o.optString("carId", "")) return@runCatching p
        }
        fallback
    }.getOrDefault("")

    private fun num(o: JSONObject, key: String): Double? {
        if (key.isEmpty() || !o.has(key) || o.isNull(key)) return null
        return when (val v = o.opt(key)) {
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull()
            else -> null
        }
    }

    private fun numFirst(o: JSONObject, vararg keys: String): Double? {
        for (k in keys) num(o, k)?.let { return it }
        return null
    }

    private fun str(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            if (!o.has(k) || o.isNull(k)) continue
            val s = o.optString(k, "").trim()
            if (s.isNotEmpty() && s != "null") return s
        }
        return ""
    }
}
