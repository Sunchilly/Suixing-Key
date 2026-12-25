package com.changan.carctrl;

import org.json.JSONObject;

/**
 * 车况字段统一判定。
 *
 * 重要实测结论（真机停驶 + 已落锁车况 2026-12-22 15:49）：
 *   云端 getCarData 返回 engineStatus=2、engineSpeed=663、engineWaterTemp=65.2，
 *   而车辆实际熄火停放并已落锁（ignitionTime 是数小时前的，转速是熄火前残留值）。
 *   因此 engineStatus / engineSpeed 不能单独作为「发动机运行」判据。
 *
 * 可靠判据：
 *   1) fireStatus：实测 "1" = 点火运行（转速 1442），"2" = 熄火（转速 0 或残留）；
 *   2) vehicleSpeed / speed：明确行驶中（>3km/h）才是运行态；
 *   3) 缺 fireStatus 时才用「转速高且车有速度」等强条件兜底，其余一律判未知（自动上锁遇未知不乱锁）。
 */
public final class CarState {
    public static final int ENGINE_UNKNOWN = -1;
    public static final int ENGINE_OFF = 0;
    public static final int ENGINE_ON = 1;

    private CarState() {
    }

    /**
     * 锁状态：true=已上锁，false=未落锁。
     * 唯一实现：优先 lockedStatus/lockStatus/doorLockStatus/centralLockStatus 的语义值，
     * 字段缺失才回退四门标志（任一为开即未落锁，全闭才认为已锁）。
     */
    public static boolean locked(JSONObject car) {
        if (car == null || car.length() == 0) return false;
        String ls = str(car, "lockedStatus", "lockStatus", "doorLockStatus", "centralLockStatus");
        if (!ls.isEmpty()) {
            String s = ls.toLowerCase(java.util.Locale.ROOT);
            if ("closed".equals(s) || "locked".equals(s) || "lock".equals(s)
                    || "1".equals(s) || "true".equals(s) || "on".equals(s) || "yes".equals(s)) return true;
            if ("open".equals(s) || "opened".equals(s) || "unlocked".equals(s)
                    || "0".equals(s) || "false".equals(s) || "off".equals(s) || "no".equals(s)) return false;
        }
        double[] doors = {num(car, "driverDoorLock"), num(car, "passengerDoorLock"),
                num(car, "leftRearDoorLock"), num(car, "rightRearDoorLock")};
        boolean has = false, anyOpen = false;
        for (double d : doors) {
            if (d >= 0) has = true;
            if (d > 0.5) anyOpen = true;
        }
        return has && !anyOpen;
    }

    public static String str(JSONObject o, String... keys) {
        if (o == null) return "";
        for (String k : keys) {
            Object v = o.opt(k);
            if (v == null || v == JSONObject.NULL) continue;
            String s = String.valueOf(v).trim();
            if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
        }
        return "";
    }

    public static double num(JSONObject o, String... keys) {
        if (o == null) return -1;
        for (String k : keys) {
            Object v = o.opt(k);
            if (v instanceof Number) return ((Number) v).doubleValue();
            if (v instanceof String && !((String) v).isEmpty()) {
                try {
                    return Double.parseDouble(((String) v).trim());
                } catch (Exception ignored) { SxLog.quiet("CarState", ignored); }
            }
        }
        return -1;
    }

    /**
     * 发动机状态：ENGINE_ON=点火/行驶，ENGINE_OFF=明确熄火，ENGINE_UNKNOWN=无法判定。
     * 不把 engineStatus / engineSpeed 的残留值当运行证据。
     */
    public static int engineState(JSONObject car) {
        if (car == null || car.length() == 0) return ENGINE_UNKNOWN;
        String fire = str(car, "fireStatus");
        String f = fire.toLowerCase(java.util.Locale.ROOT);
        double speed = num(car, "vehicleSpeed", "speed");
        // 1) 车速明确在行驶（>3km/h）：无论其它字段怎么说都属于运行状态
        if (speed > 3) return ENGINE_ON;
        // 2) fireStatus 是实测最可靠的字段：1=点火运行, 2=熄火
        if ("1".equals(f) || "on".equals(f) || "true".equals(f)
                || "running".equals(f) || "started".equals(f) || "start".equals(f)) {
            return ENGINE_ON;
        }
        if ("2".equals(f) || "0".equals(f) || "off".equals(f) || "false".equals(f)
                || "stopped".equals(f) || "stop".equals(f)) {
            return ENGINE_OFF;
        }
        // 3) fireStatus 缺失/异常值：仅用强证据兜底，否则未知（宁可不自动上锁也不误判）
        double rpm = num(car, "engineSpeed", "engineRPM");
        double es = num(car, "engineStatus");
        if (es >= 0 && es < 0.5 && rpm >= 0 && rpm <= 100) return ENGINE_OFF;
        if (rpm > 1500 && speed > 1) return ENGINE_ON;
        if (es == 1 && rpm > 100) return ENGINE_ON;
        return ENGINE_UNKNOWN;
    }

    public static boolean engineRunning(JSONObject car) {
        return engineState(car) == ENGINE_ON;
    }

    /** 发动机状态的中文描述（用于日志 / 界面文案）。 */
    public static String engineLabel(JSONObject car) {
        int s = engineState(car);
        return s == ENGINE_ON ? "运行中" : (s == ENGINE_OFF ? "已熄火" : "无法判定");
    }

    /** 关键字段快照（日志用）。 */
    public static String brief(JSONObject car) {
        if (car == null) return "car=null";
        return "fireStatus=" + str(car, "fireStatus")
                + " engineStatus=" + str(car, "engineStatus")
                + " engineSpeed=" + str(car, "engineSpeed", "engineRPM")
                + " vehicleSpeed=" + str(car, "vehicleSpeed", "speed")
                + " lockedStatus=" + str(car, "lockedStatus", "lockStatus", "doorLockStatus")
                + " checkTime=" + str(car, "checkTime", "deviceTime", "terminalTime");
    }
}
