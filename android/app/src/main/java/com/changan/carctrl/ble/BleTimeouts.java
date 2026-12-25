package com.changan.carctrl.ble;

/**
 * 蓝牙链路的全部时间预算。数值集中在这里，引擎、GATT 客户端与认证会话都从这里取，
 * 避免同一个语义在不同文件里写成三个不同的魔数。
 *
 * <p>预算层级由内到外，外层必须大于内层，否则内层还没到点就被外层掐断：
 * <ol>
 *   <li>{@link #GATT_CONNECT_MS}：一次系统级建链回调的等待时间；</li>
 *   <li>{@link #ATTEMPT_FIRST_MS} / {@link #ATTEMPT_RETRY_MS}：单支尝试预算，到点即放弃交给退避；</li>
 *   <li>{@link #WAKE_WINDOW_MS}：失败后定向唤醒车机的等待窗口；</li>
 *   <li>{@link #LINK_MS}：纯建链场景的总上限（含扫描、候选、认证）；</li>
 *   <li>{@link #COMMAND_MS}：控车场景的总上限，建链预算在这条路径上会被压到不超过它。</li>
 * </ol>
 */
final class BleTimeouts {

    private BleTimeouts() {
    }

    /** 底层 GATT 建链回调等待。 */
    static final long GATT_CONNECT_MS = 20000L;

    /** 首次建链尝试预算：车机深度休眠时快速失败，交给下一轮退避。 */
    static final long ATTEMPT_FIRST_MS = 6000L;

    /** 重试尝试预算。 */
    static final long ATTEMPT_RETRY_MS = 4000L;

    /** 建链失败后定向唤醒的等待窗口。 */
    static final long WAKE_WINDOW_MS = 8000L;

    /** 失败重试间隔。 */
    static final long RETRY_DELAY_MS = 1500L;

    /** 纯建链总预算。 */
    static final long LINK_MS = 36000L;

    /** 单次控车总预算（含建链与等待确认）。 */
    static final long COMMAND_MS = 25000L;

    /** 认证会话有效期。 */
    static final long SESSION_TTL_MS = 5 * 60 * 1000L;
}
