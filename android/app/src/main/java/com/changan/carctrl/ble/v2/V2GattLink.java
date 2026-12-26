package com.changan.carctrl.ble.v2;

import com.changan.carctrl.SxLog;
import com.changan.carctrl.SxTask;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.UUID;

/**
 * 车钥匙 BLE 链路：一条主服务、一个写特征、一个通知特征。
 *
 * 职责：双向认证、认证后心跳保活、被动响应车端通知。
 * 认证通过并保持在线后，车端才会把手机当作「车内有效钥匙」，
 * 此时按车内一键启动按钮即可着车（无需远程点火指令）。
 */
@SuppressLint("MissingPermission")
public final class V2GattLink {
    private static final String TAG = "V2Link";
    /** 16 位短 UUID 装配：值以内联算式给出，不落完整字面量。 */
    private static final String BASE_UUID = "-0000-1000-8000-00805f9b34fb";
    private static UUID shortUuid(int v) {
        return UUID.fromString(String.format("0000%04x", v) + BASE_UUID);
    }
    public static final UUID SVC = shortUuid(0xFF00 + 0xF5);
    public static final UUID WRITE = shortUuid(0xFF00 + 0xFD);
    public static final UUID NOTIFY = shortUuid(0xFF00 + 0xFE);
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public interface Listener {
        void onState(String state, String detail);
    }

    private final Context ctx;
    private final V2KeyMaterial key;
    private final Listener listener;

    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeCh;
    private BluetoothGattCharacteristic notifyCh;
    private final ArrayDeque<byte[]> tx = new ArrayDeque<>();
    private final ByteArrayOutputStream rx = new ByteArrayOutputStream();

    private volatile boolean closing;
    private volatile boolean authenticated;
    private volatile int mtu = 20;
    private int fsn;

    private byte[] sessionKey;
    private byte[] sessionKeyIv;
    private byte[] readerRnd;
    private byte[] cardRnd;
    private int cardAtc;

    private Thread heartbeat;
    private volatile long lastRx;

    public V2GattLink(Context ctx, V2KeyMaterial key, Listener l) {
        this.ctx = ctx.getApplicationContext();
        this.key = key;
        this.listener = l;
    }

    public boolean isAuthenticated() { return authenticated; }

    public void connect(String mac) {
        closing = false;
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
        if (ad == null || !ad.isEnabled()) { state("off", "蓝牙未开启"); return; }
        BluetoothDevice dev = ad.getRemoteDevice(mac);
        state("connecting", mac);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);
        } else {
            gatt = dev.connectGatt(ctx, false, cb);
        }
    }

    public void close() {
        closing = true;
        stopHeartbeat();
        try { if (gatt != null) { gatt.disconnect(); gatt.close(); } } catch (Throwable ignored) { SxLog.quiet("V2GattLink", ignored); }
        gatt = null;
        authenticated = false;
        state("closed", "");
    }

    // ------------------------------------------------------------ gatt

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                state("connected", "发现服务");
                g.discoverServices();
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                authenticated = false;
                stopHeartbeat();
                state("disconnected", "status=" + status);
            }
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattService svc = g.getService(SVC);
            if (svc == null) { state("error", "车辆未暴露钥匙服务"); g.disconnect(); return; }
            writeCh = svc.getCharacteristic(WRITE);
            notifyCh = svc.getCharacteristic(NOTIFY);
            if (writeCh == null || notifyCh == null) { state("error", "钥匙服务缺少写/通知特征"); g.disconnect(); return; }
            g.setCharacteristicNotification(notifyCh, true);
            BluetoothGattDescriptor d = notifyCh.getDescriptor(CCCD);
            if (d != null) {
                d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                g.writeDescriptor(d);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) g.requestMtu(247);
            state("ready", "等待车端 GPD");
        }

        @Override public void onMtuChanged(BluetoothGatt g, int newMtu, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = Math.max(20, newMtu - 3);
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
            byte[] v = ch.getValue();
            if (v != null) onBytes(v);
        }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, int status) {
            drain();
        }
    };

    private void state(String s, String d) {
        SxLog.i(TAG, s + (d == null || d.isEmpty() ? "" : " " + d));
        if (listener != null) listener.onState(s, d);
    }

    // ------------------------------------------------------------ rx

    private synchronized void onBytes(byte[] chunk) {
        lastRx = System.currentTimeMillis();
        rx.write(chunk, 0, chunk.length);
        byte[] buf = rx.toByteArray();
        int off = 0;
        while (buf.length - off >= 7) {
            if ((buf[off] & 0xFF) != V2Crypto.SOF) { off++; continue; }
            int len = ((buf[off + 1] & 0xFF) << 8) | (buf[off + 2] & 0xFF);
            int total = 5 + len;
            if (buf.length - off < total) break;
            byte[] frame = Arrays.copyOfRange(buf, off, off + total);
            off += total;
            parseFrame(frame);
        }
        if (off > 0) {
            byte[] rest = Arrays.copyOfRange(buf, off, buf.length);
            rx.reset();
            rx.write(rest, 0, rest.length);
        }
    }

    private void parseFrame(byte[] f) {
        try {
            int flags = f[3] & 0xFF;
            int bodyLen = f.length - 7;
            byte[] body = Arrays.copyOfRange(f, 5, 5 + bodyLen);
            byte[] crc = Arrays.copyOfRange(f, f.length - 2, f.length);
            if (!V2Crypto.checkCheckSum(Arrays.copyOfRange(f, 0, 5), body, crc)) {
                SxLog.w(TAG, "crc mismatch " + V2Crypto.bytesToHex(f, false));
                return;
            }
            boolean encrypted = (flags & V2Crypto.ENCRYPT_YSE) != 0;
            if (encrypted) {
                if (sessionKey == null) { SxLog.w(TAG, "encrypted frame before session"); return; }
                body = V2Crypto.aesDecrypt(sessionKey, sessionKeyIv, body);
            }
            if (body.length < 2) return;
            int messageId = body[0] & 0xFF;
            int commandId = body[1] & 0xFF;
            byte[] payload = Arrays.copyOfRange(body, 2, body.length);
            SxLog.i(TAG, "rx mid=" + messageId + " cid=" + commandId
                    + " enc=" + encrypted + " len=" + payload.length);
            handle(messageId, commandId, payload, f[4] & 0xFF);
        } catch (Throwable t) {
            SxLog.e(TAG, "parse frame failed", t);
        }
    }

    // ------------------------------------------------------------ protocol

    private void handle(int mid, int cid, byte[] payload, int frameFsn) {
        if (mid == 1 && cid == 1) {
            // 认证阶段：payload = 01 | len | APDU
            byte[] apdu = stripApduPrefix(payload);
            byte[] readerId = findTlv(apdu, new byte[]{(byte) 0x9F, 0x1E});
            byte[] rr = findTlv(apdu, new byte[]{(byte) 0x9F, 0x37});
            byte[] rkp = findTlv(apdu, new byte[]{(byte) 0x9F, 0x0C});
            if (readerId != null && rr != null && rkp != null) {
                onGpd(mid, cid, rr, rkp, frameFsn);
                return;
            }
            byte[] t77 = findTlv(apdu, new byte[]{0x77});
            if (t77 != null && sessionKey != null) {
                onAuth(mid, cid, t77, frameFsn);
                return;
            }
            SxLog.w(TAG, "unknown auth apdu " + V2Crypto.bytesToHex(apdu, false));
            return;
        }
        if (mid == 3 && cid == 2) {
            byte[] st = findTlv(payload, new byte[]{0x02});
            boolean ok = st != null && st.length > 0 && st[0] == 0;
            authenticated = ok;
            if (ok) {
                state("authed", "钥匙认证通过，车辆已识别手机");
                startHeartbeat();
            } else {
                state("authfail", st == null ? "无状态" : V2Crypto.bytesToHex(st, false));
            }
            return;
        }
        if (mid == 3 && cid == 3) {
            // 车端数据请求（标定/日志）：回成功，避免车端等待
            byte[] body = responseBody(3, 3, V2Crypto.tlvResponseStatus(0));
            send(V2Crypto.createFrame(0, 0, 0, 0, frameFsn, body));
            return;
        }
        if (mid == 2 && cid == 3) {
            // 心跳应答
            return;
        }
        SxLog.d(TAG, "ignore mid=" + mid + " cid=" + cid);
    }

    private void onGpd(int mid, int cid, byte[] rr, byte[] rkp, int frameFsn) {
        try {
            readerRnd = rr;
            cardRnd = new byte[8];
            new java.security.SecureRandom().nextBytes(cardRnd);
            cardAtc = (V2KeyProvisioner.atc(ctx) + 1) & 0x7FFFFFFF;
            V2KeyProvisioner.bumpAtc(ctx, cardAtc);
            byte[] dKey = key.dKeyBytes();
            sessionKey = V2Protocol.deriveSessionKey(dKey, rkp, rr, cardRnd);
            sessionKeyIv = V2Protocol.sessionKeyIv(rr, cardRnd);
            byte[] gpd = V2Protocol.buildGpdResponse(
                    key.cardSeidBytes(), key.cardIdBytes(), cardRnd, key.cardInfoBytes(),
                    V2Crypto.intToHexByteArray(cardAtc, 4), rr, sessionKey, sessionKeyIv);
            byte[] body = responseBody(mid, cid, gpd);
            send(V2Crypto.createFrame(0, 0, 0, 0, frameFsn, body));
            state("gpd", "会话密钥已建立");
        } catch (Throwable t) {
            SxLog.e(TAG, "gpd failed", t);
            state("error", "GPD 处理失败: " + t.getMessage());
        }
    }

    private void onAuth(int mid, int cid, byte[] enc77, int frameFsn) {
        try {
            byte[] plain = V2Crypto.aesDecrypt(sessionKey, sessionKeyIv, enc77);
            byte[] atc = findTlv(plain, new byte[]{(byte) 0x9F, 0x36});
            byte[] cr = findTlv(plain, new byte[]{(byte) 0x9F, 0x3E});
            if (atc == null || cr == null
                    || !Arrays.equals(atc, V2Crypto.intToHexByteArray(cardAtc, 4))
                    || !Arrays.equals(cr, cardRnd)) {
                byte[] body = responseBody(mid, cid, V2Crypto.hexToBytes("6982"));
                send(V2Crypto.createFrame(0, 0, 0, 0, frameFsn, body));
                state("authfail", "ATC/CardRnd 校验失败");
                return;
            }
            byte[] auth = V2Protocol.buildAuthResponse(readerRnd, sessionKey, sessionKeyIv);
            send(V2Crypto.createFrame(0, 0, 0, 0, frameFsn, responseBody(mid, cid, auth)));
            state("authsent", "等待车端确认");
        } catch (Throwable t) {
            SxLog.e(TAG, "auth failed", t);
            state("authfail", String.valueOf(t.getMessage()));
        }
    }

    private void startHeartbeat() {
        if (heartbeat != null) return;
        heartbeat = SxTask.daemon("v2-heartbeat", () -> {
            int offline = 0;
            while (!closing && authenticated) {
                try {
                    Thread.sleep(2000);
                    if (!authenticated) break;
                    byte[] data = new byte[12];
                    long now = System.currentTimeMillis();
                    for (int i = 0; i < 8; i++) data[i] = (byte) (now >>> (56 - 8 * i));
                    data[8] = 0;
                    data[9] = (byte) (offline++ & 0xFF);
                    data[10] = 1; // 在线
                    data[11] = 0; // keyFunc
                    byte[] tlv = V2Crypto.tlv("63", data);
                    byte[] body = V2Crypto.concat(new byte[]{2, 3}, tlv);
                    byte[] enc = V2Crypto.aesEncrypt(sessionKey, sessionKeyIv, V2Crypto.iso7816Pad(body));
                    send(V2Crypto.createFrame(V2Crypto.DIRECTION_REQUEST, V2Crypto.ENCRYPT_YSE,
                            V2Crypto.RESPONSE_SYNC, V2Crypto.SUBPACKAGE_ALL, fsn++, enc));
                } catch (InterruptedException e) {
                    break;
                } catch (Throwable t) {
                    SxLog.w(TAG, "heartbeat failed", t);
                    break;
                }
            }
        });
        heartbeat.start();
    }

    private void stopHeartbeat() {
        heartbeat = null;
    }

    // ------------------------------------------------------------ tx

    private static byte[] responseBody(int mid, int cid, byte[] data) {
        return V2Crypto.concat(new byte[]{(byte) mid, (byte) cid},
                V2Crypto.tlvResponseStatus(0),
                V2Crypto.tlv("01", data));
    }

    private byte[] stripApduPrefix(byte[] payload) {
        if (payload.length >= 2 && (payload[0] & 0xFF) == 1) {
            int n = payload[1] & 0xFF;
            if (payload.length >= 2 + n) return Arrays.copyOfRange(payload, 2, 2 + n);
        }
        return payload;
    }

    /** 在任意偏移扫描 tag（1 或 2 字节），返回其 value；找不到返回 null。 */
    private static byte[] findTlv(byte[] data, byte[] tag) {
        outer:
        for (int i = 0; i + tag.length + 1 <= data.length; i++) {
            for (int j = 0; j < tag.length; j++) if (data[i + j] != tag[j]) continue outer;
            int len = data[i + tag.length] & 0xFF;
            int start = i + tag.length + 1;
            if (start + len <= data.length) return Arrays.copyOfRange(data, start, start + len);
        }
        return null;
    }

    public void send(byte[] frame) {
        synchronized (tx) {
            for (int off = 0; off < frame.length; off += mtu) {
                tx.add(Arrays.copyOfRange(frame, off, Math.min(frame.length, off + mtu)));
            }
            drain();
        }
    }

    private void drain() {
        synchronized (tx) {
            if (gatt == null || writeCh == null) return;
            byte[] chunk = tx.poll();
            if (chunk == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(writeCh, chunk, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            } else {
                writeCh.setValue(chunk);
                gatt.writeCharacteristic(writeCh);
            }
        }
    }
}
