package io.github.aw1y2z.changan.data;

/**
 * libdkcore.so 的 JNI 门面（33 个 native 方法，签名与原生库导出表一致）。
 *
 * 云端申请/下载蓝牙钥匙流程需要以下方法：
 *  - envCheck()/verifyLib(): 环境与 so 完整性检测
 *  - buildCsrBody()/wrapCsr(): 构造并封装证书签名请求
 *  - hexEncode()/str(): 编码与内置字符串表（str(44)=appId, str(47)=主机, str(48)=路径）
 *
 * so 通过 RegisterNatives 绑定本类，包名/类名不可改。协议帧方法（frame*）
 * 保留以便自检复用；日常蓝牙控车使用纯 Java 的 engine.protocol.* 实现。
 */
public final class DkCore {
    public static final DkCore INSTANCE = new DkCore();

    private static boolean loaded;
    private static String loadError;

    static {
        try {
            System.loadLibrary("dkcore");
            loaded = true;
        } catch (Throwable t) {
            loadError = String.valueOf(t);
            loaded = false;
        }
    }

    private DkCore() {
    }

    public static boolean isLoaded() { return loaded; }
    public static String loadError() { return loadError; }

    public final native int applySoPatches(String str);
    public final native byte[] buildCsrBody(byte[] bArr, String str, String str2, String str3, long j, long j2);
    public final native byte[] buildEngine(byte[] bArr, byte[] bArr2);
    public final native byte[] controlIv(int i);
    public final native int crc16(byte[] bArr, int i, int i2);
    public final native int envCheck();
    public final native byte[] extractSga(byte[] bArr);
    public final native byte[] frameAuth(int i, byte[] bArr, byte[] bArr2, byte[] bArr3, byte[] bArr4, byte[] bArr5);
    public final native byte[] frameCmd(int i, byte[] bArr);
    public final native byte[] frameControl(byte[] bArr);
    public final native byte[] frameHeartbeat(byte[] bArr);
    public final native byte[] frameOperate(byte[] bArr, byte[] bArr2);
    public final native byte[] frameSelectAid();
    public final native byte[] frameStoreChunk(int i, int i2, byte[] bArr);
    public final native byte[] frameStoreData(long j);
    public final native byte[] frameU2f(byte[] bArr, byte[] bArr2);
    public final native byte[] heartbeat16(int i, int i2, int i3);
    public final native String hexEncode(byte[] bArr);
    public final native byte[] mcuActivate16();
    public final native int opCode(int i);
    public final native byte[] pad(byte[] bArr);
    public final native byte[] plain48(byte[] bArr, int i);
    public final native byte[] plain48Raw(byte[] bArr, byte[] bArr2);
    public final native byte[] plainOperate(int i, int i2);
    public final native void resetSeq();
    public final native byte[] scp03MacInput(byte[] bArr, byte[] bArr2);
    public final native void setSig(String str);
    public final native String str(int i);
    public final native int tdpMode();
    public final native byte[] u2fMacInput(byte[] bArr, byte[] bArr2);
    public final native byte[] u2fTriggerTlv(byte[] bArr);
    public final native int verifyLib(String str);
    public final native byte[] wrapCsr(byte[] bArr, byte[] bArr2);
}
