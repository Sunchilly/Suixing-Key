package com.changan.carctrl.ble;

import com.changan.carctrl.SxLog;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.os.Build;
import android.util.Log;

import com.changan.carctrl.engine.protocol.Crc16;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 纯 Java BLE GATT 客户端：扫描、连接、读写与通知订阅。
 *
 * 流程：connectGatt(TRANSPORT_LE) → requestMtu(247) → discoverServices →
 * 按固定 UUID 找到写特征/通知特征并开启 CCCD → 写请求、按帧重组通知、CRC 校验、
 * 校验 0x9000 应答码后返回 payload。
 */
public final class BleGattClient {
    private static final String TAG = "BleGattClient";

    /** 车辆 BLE 地址不写死、不设默认值：由扫描发现并经 SELECT AID 校验后写入 BleScanner 地址池。 */

    /** DkCore.str(6)：写特征 UUID。 */
    public static final UUID WRITE_UUID = UUID.fromString("5db803c8-3db3-49c8-983f-af3ed48ce849");
    /** DkCore.str(7)：通知特征 UUID。 */
    public static final UUID NOTIFY_UUID = UUID.fromString("5701cebb-6dac-44e5-80a3-42ca901c06ad");
    /** DkCore.str(5)：SDK 中的第三个 UUID（服务识别用，保留供诊断）。 */
    public static final UUID SERVICE_UUID = UUID.fromString("160edd70-4d08-401d-b994-7c905c171728");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public interface LogSink {
        void log(String text);
    }

    private final Context ctx;
    private final LogSink sink;
    private final LinkedBlockingQueue<byte[]> chunks = new LinkedBlockingQueue<>();
    /**
     * send/close 用独立锁：close 不能排在「写+等应答」后面，
     * 否则后台长效连接关闭链路时要被一次最长十几秒的 send 阻塞。
     */
    private final Object sendLock = new Object();
    private volatile boolean closing;
    // 每次发起连接都重置：CountDownLatch 一次性，若同一实例复用会导致二次 connect 直接“假成功”
    private volatile CountDownLatch connectLatch = new CountDownLatch(1);
    private volatile CountDownLatch serviceLatch = new CountDownLatch(1);
    private volatile CountDownLatch mtuLatch = new CountDownLatch(1);
    private volatile CountDownLatch descLatch = new CountDownLatch(1);

    private void resetLatches() {
        connectLatch = new CountDownLatch(1);
        serviceLatch = new CountDownLatch(1);
        mtuLatch = new CountDownLatch(1);
        descLatch = new CountDownLatch(1);
        disconnectStatus = -1;
    }

    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar;
    private BluetoothGattCharacteristic notifyChar;
    private volatile int lastCode = -1;
    private volatile int disconnectStatus = -1;
    private volatile boolean connected;
    private volatile boolean autoMode;
    private volatile String targetMac;
    private volatile int lastRssi = Integer.MIN_VALUE;
    private volatile String lastAcceptedFrame = "";

    public BleGattClient(Context context, LogSink sink) {
        this(context, sink, null);
    }

    public BleGattClient(Context context, LogSink sink, String targetMac) {
        this.ctx = context.getApplicationContext();
        this.sink = sink == null ? s -> SxLog.i(TAG, s) : sink;
        this.targetMac = (targetMac == null || targetMac.isEmpty()) ? null : targetMac.toUpperCase(Locale.ROOT);
    }

    /** 目标车辆 MAC；未指定时返回空串（必须来自扫描/地址池/近车服务，不使用任何默认地址）。 */
    public String targetMac() {
        return targetMac == null ? "" : targetMac;
    }

    public void setTargetMac(String mac) {
        this.targetMac = (mac == null || mac.isEmpty()) ? null : mac.toUpperCase(Locale.ROOT);
    }

    /** 读取当前连接设备的 RSSI（dBm）；失败返回 Integer.MIN_VALUE。 */
    public int readRssi(long timeoutMs) {
        BluetoothGatt g = gatt;
        if (g == null || !connected) return Integer.MIN_VALUE;
        lastRssi = Integer.MIN_VALUE;
        try {
            if (!g.readRemoteRssi()) return Integer.MIN_VALUE;
        } catch (Throwable t) {
            return Integer.MIN_VALUE;
        }
        long deadline = System.currentTimeMillis() + Math.max(300L, timeoutMs);
        while (System.currentTimeMillis() < deadline) {
            if (lastRssi != Integer.MIN_VALUE) return lastRssi;
            try {
                Thread.sleep(50L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return lastRssi;
    }

    public boolean isConnected() {
        return connected && gatt != null && writeChar != null;
    }

    public int lastCode() {
        return lastCode;
    }

    /** 默认建链超时，数值与层级见 {@link BleTimeouts#GATT_CONNECT_MS}。 */
    public static final long DEFAULT_CONNECT_TIMEOUT_MS = BleTimeouts.GATT_CONNECT_MS;

    public boolean connect() {
        return connect(DEFAULT_CONNECT_TIMEOUT_MS);
    }

    /** 系统托管模式已停用（回退应用直连），始终返回 false。 */
    public boolean isAutoPending() {
        return false;
    }

    /**
     * 系统托管连接已停用：回退为应用内直连模式（connect() 使用 autoConnect=false）。
     * 保留方法仅用于兼容旧调用，始终返回 false，不再向系统蓝牙栈移交 GATT。
     */
    public synchronized boolean connectAuto() {
        log("系统托管连接已停用（回退应用直连模式）");
        return false;
    }

    /**
     * 连接车辆并等待服务发现 + MTU 协商完成。
     * timeoutMs 为本次建链总预算，超时立即关闭连接并返回 false（供上层超时阻断）。
     */
    public synchronized boolean connect(long timeoutMs) {
        String mac = targetMac();
        if (mac == null || mac.isEmpty()) {
            log("未指定目标车辆 MAC，请先靠近车辆扫描发现");
            return false;
        }
        log("目标 " + SxLog.mac(mac));
        long budget = Math.max(1000L, timeoutMs);
        long deadline = System.currentTimeMillis() + budget;
        try {
            BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                log("蓝牙未开启");
                return false;
            }
            BluetoothDevice device;
            try {
                device = adapter.getRemoteDevice(mac);
            } catch (Throwable t) {
                device = null;
            }
            if (device == null) {
                Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                if (bonded != null) {
                    for (BluetoothDevice d : bonded) {
                        String name = d.getName();
                        if (name != null && name.toUpperCase(Locale.ROOT).contains("CHANGAN")) {
                            device = d;
                            break;
                        }
                    }
                }
            }
            if (device == null) {
                log("未找到目标蓝牙设备");
                return false;
            }
            log("目标 " + SxLog.mac(device.getAddress()));
            // 回退：应用内直连（autoConnect=false）。autoConnect=true 会把建链移交给系统蓝牙栈托管，
            // 实测车端数字钥匙对系统托管链路不认可（无法点火/感应解锁），故恢复由 App 主动直连。
            resetLatches();
            closing = false;
            gatt = device.connectGatt(ctx, false, callback, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) {
                log("connectGatt 返回 null");
                return false;
            }
            final CountDownLatch cLatch = connectLatch;
            final CountDownLatch sLatch = serviceLatch;
            final CountDownLatch mLatch = mtuLatch;
            final CountDownLatch dLatch = descLatch;
            long remain = deadline - System.currentTimeMillis();
            if (remain <= 0 || !cLatch.await(remain, TimeUnit.MILLISECONDS)) {
                log("连接超时（" + (budget / 1000) + "s），超时阻断");
                close();
                return false;
            }
            if (disconnectStatus != 0) {
                log("连接失败 status=" + disconnectStatus);
                close();
                return false;
            }
            remain = deadline - System.currentTimeMillis();
            if (remain <= 0 || !sLatch.await(remain, TimeUnit.MILLISECONDS)) {
                log("服务发现超时，阻断");
                close();
                return false;
            }
            if (writeChar == null) {
                log("未找到写特征");
                close();
                return false;
            }
            remain = deadline - System.currentTimeMillis();
            if (remain > 0 && !mLatch.await(Math.min(remain, 1500L), TimeUnit.MILLISECONDS)) {
                log("MTU 协商未完成，首帧可能被降级为长写");
            }
            remain = deadline - System.currentTimeMillis();
            if (remain > 0 && !dLatch.await(Math.min(remain, 1000L), TimeUnit.MILLISECONDS)) {
                log("CCCD 写入确认较慢，稍后写特征");
            }
            return true;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            close();
            return false;
        } catch (Throwable t) {
            log("连接异常 " + t);
            close();
            return false;
        }
    }

    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            log("连接状态 " + newState + " status=" + status);
            if (newState == BluetoothGatt.STATE_CONNECTED) {
                connected = true;
                disconnectStatus = 0;
                try {
                    g.requestMtu(247);
                    g.discoverServices();
                } catch (Throwable t) {
                    log("MTU/服务发现异常 " + t);
                }
                connectLatch.countDown();
            } else {
                connected = false;
                if (status != 0) {
                    disconnectStatus = status;
                }
                connectLatch.countDown();
                serviceLatch.countDown();
                mtuLatch.countDown();
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            log("MTU=" + mtu + " status=" + status);
            mtuLatch.countDown();
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattCharacteristic fallback = null;
            try {
                // 第一遍：找写特征 + 优先认准车机通知 UUID（不再盲目订阅所有可通知特征）
                for (BluetoothGattService service : g.getServices()) {
                    for (BluetoothGattCharacteristic ch : service.getCharacteristics()) {
                        int props = ch.getProperties();
                        UUID uuid = ch.getUuid();
                        if (WRITE_UUID.equals(uuid)) {
                            writeChar = ch;
                        }
                        boolean notifiable = (props & 0x30) != 0;
                        if (!notifiable) {
                            continue;
                        }
                        if (NOTIFY_UUID.equals(uuid)) {
                            notifyChar = ch;
                        } else if (fallback == null) {
                            fallback = ch;
                        }
                    }
                }
                if (notifyChar == null && fallback != null) {
                    notifyChar = fallback;
                    log("未找到标准通知 UUID，退回订阅 " + fallback.getUuid());
                }
                // 只订阅选定的那一个特征：写 CCCD 是异步操作，回调线程里连开多个会互相打断
                if (notifyChar != null) {
                    int props = notifyChar.getProperties();
                    boolean ok = g.setCharacteristicNotification(notifyChar, true);
                    BluetoothGattDescriptor desc = notifyChar.getDescriptor(CCCD);
                    if (desc != null) {
                        byte[] value = (props & 0x20) != 0
                                ? BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                                : BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;
                        if (Build.VERSION.SDK_INT >= 33) {
                            g.writeDescriptor(desc, value);
                        } else {
                            desc.setValue(value);
                            g.writeDescriptor(desc);
                        }
                    }
                    log("订阅通知 " + notifyChar.getUuid() + " ok=" + ok
                            + ", 写特征=" + (writeChar == null ? "null" : writeChar.getUuid()));
                } else {
                    log("未找到可通知特征，写特征=" + (writeChar == null ? "null" : writeChar.getUuid()));
                }
            } catch (Throwable t) {
                log("服务发现处理异常 " + t);
            }
            serviceLatch.countDown();
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] value = ch.getValue();
            if (value != null && value.length > 0) {
                chunks.offer(value.clone());
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] value) {
            if (value != null && value.length > 0) {
                chunks.offer(value.clone());
            }
        }

        @Override
        public void onReadRemoteRssi(BluetoothGatt g, int rssi, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                lastRssi = rssi;
            }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            descLatch.countDown();
        }
    };

    /**
     * 写一帧并等待应答。
     *
     * flags（与原始 si.b 对齐）:
     *  bit1(0x2)  - 不跳过 0x9000 重复应答
     *  bit3(0x8)  - 跳过 0x9000 结尾校验（置位=不要求末尾 90 00）
     *  bit4(0x10) - 不按 0x9000 跳过应答
     *  未置 0x8 时，只有 payload 末尾（可带 0x23）为 90 00 才算有效应答。
     */
    public byte[] send(byte[] request, long waitSec, int flags) {
        synchronized (sendLock) {
            return sendLocked(request, waitSec, flags);
        }
    }

    private byte[] sendLocked(byte[] request, long waitSec, int flags) {
        chunks.clear();
        BluetoothGatt g = gatt;
        BluetoothGattCharacteristic w = writeChar;
        if (request == null || g == null || w == null || closing) {
            return null;
        }
        log("→ " + hex(request));
        boolean written = false;
        for (int attempt = 0; attempt < 8; attempt++) {
            if (closing) {
                log("链路正在关闭，放弃写入");
                return null;
            }
            try {
                int rc;
                if (Build.VERSION.SDK_INT >= 33) {
                    rc = g.writeCharacteristic(w, request,
                            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                } else {
                    w.setValue(request);
                    rc = g.writeCharacteristic(w) ? 0 : -1;
                }
                if (rc == 0) {
                    written = true;
                    break;
                }
                log("写入忙/失败 rc=" + rc + "，重试 " + (attempt + 1));
            } catch (Throwable t) {
                log("写入异常 " + t);
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException ignored) { SxLog.quiet("BleGattClient", ignored); }
        }
        if (!written) {
            log("写入失败");
            return null;
        }
        try {
            Thread.sleep(250);
        } catch (InterruptedException ignored) { SxLog.quiet("BleGattClient", ignored); }
        long deadline = System.currentTimeMillis() + waitSec * 1000L;
        byte[] pending = new byte[0];
        while (System.currentTimeMillis() < deadline) {
            if (!connected) {
                log("连接已断开，中止等待");
                return null;
            }
            byte[] chunk;
            try {
                chunk = chunks.poll(400, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            if (chunk == null) {
                continue;
            }
            log("收到通知 len=" + chunk.length + " " + hex(chunk));
            pending = concat(pending, chunk);
            while (pending.length >= 5) {
                int len = ((pending[3] & 0xff) << 8) | (pending[4] & 0xff);
                int total = len + 5;
                if (len < 2 || pending.length < total) {
                    break;
                }
                byte[] frame = Arrays.copyOfRange(pending, 0, total);
                pending = Arrays.copyOfRange(pending, total, pending.length);
                // 实测帧：total = len+5，CRC = crc16(frame, 2, len+1)（覆盖 [2, total-2)，不含末尾 2 字节 CRC）
                int crc = Crc16.crc16(frame, 2, len + 1);
                int inCrc = (frame[total - 2] & 0xff) | ((frame[total - 1] & 0xff) << 8);
                if (crc != inCrc) {
                    log("CRC 不符，丢弃 frame=" + hex(frame) + " calc=" + Integer.toHexString(crc)
                            + " in=" + Integer.toHexString(inCrc) + " len=" + len + " pend=" + pending.length);
                    continue;
                }
                int code = ((frame[5] & 0xff) << 8) | (frame[6] & 0xff);
                String frameHex = hex(frame);
                log("← " + frameHex);
                lastCode = code;
                byte[] payload = Arrays.copyOfRange(frame, 7, frame.length - 2);
                // 车机偶尔重发上一帧数据（seq 相同），直接忽略避免被下一条命令当应答
                if (code != 0x9000 && frameHex.equals(lastAcceptedFrame)) {
                    log("   忽略重复数据帧");
                    continue;
                }
                // 纯 ACK 帧（code=0x9000、无数据体）：时间戳/写证书（flags=0x18）车机只回这一帧，直接按成功返回。
                // 认证帧（flags=0x0A）的纯 ACK 只是写入确认，真正结果在后续帧，继续等待（由 skipB 跳过）。
                if (code == 0x9000 && payload.length == 0 && (flags & 0x10) != 0) {
                    log("   ACK 9000");
                    lastAcceptedFrame = frameHex;
                    return payload;
                }
                int skipA = (flags & 0x02) != 0 ? -1 : 0x9000;
                int skipB = (flags & 0x10) != 0 ? -1 : 0x9000;
                if (skipA >= 0 && code == skipA) {
                    log("   跳过重复应答");
                    continue;
                }
                if (skipB >= 0 && code == skipB) {
                    continue;
                }
                // 原始 si.b：0x08 位未置位时必须校验尾部 90 00（可带 0x23）；置位则跳过校验。
                if ((flags & 0x08) == 0) {
                    int n = payload.length;
                    if (n >= 3 && (payload[n - 1] & 0xff) == 0x23) {
                        n--;
                    }
                    if (n < 2 || (payload[n - 2] & 0xff) != 0x90 || (payload[n - 1] & 0xff) != 0) {
                        log("   非 9000 应答，继续等");
                        continue;
                    }
                }
                lastAcceptedFrame = frameHex;
                return payload;
            }
        }
        log("等应答超时");
        return null;
    }

    public synchronized void close() {
        closing = true;
        BluetoothGatt g = gatt;
        gatt = null;
        writeChar = null;
        notifyChar = null;
        connected = false;
        autoMode = false;
        try {
            if (g != null) {
                g.disconnect();
            }
        } catch (Throwable ignored) { SxLog.quiet("BleGattClient", ignored); }
        try {
            if (g != null) {
                g.close();
            }
        } catch (Throwable ignored) { SxLog.quiet("BleGattClient", ignored); }
    }

    private void log(String s) {
        sink.log(s);
        SxLog.i(TAG, s);
    }

    static String hex(byte[] b) {
        return b == null ? "null" : com.changan.carctrl.engine.protocol.ByteUtil.toHex(b);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        return com.changan.carctrl.engine.protocol.ByteUtil.concat(a, b);
    }
}
