/**
 * CyWall TLS 门面：按原生库 RegisterNatives 约定的全限定类名与签名做 JNI 绑定声明。
 * ------------------------------------------------------------
 * 本类只承载 JNI 方法签名与少量值对象；TLS 握手、密钥协商与证书校验全部在
 * libcywall_wrapper.so 内完成，本仓库不包含该原生库。
 * 类名与包名由原生侧按全限定名绑定，改动会导致运行期绑定失败，请勿重命名。
 */
package com.changan.carctrl.keytls.nativebridge.cywalltls;

import android.content.Context;
import android.content.ContextWrapper;
import com.changan.carctrl.keytls.nativebridge.cywalltls.tls.ConnectionInfoObject;

public final class CyWallWrapper {
    public static final int CYWALL_SUCCESS = 0;
    private static final CyWallWrapper mInstance = new CyWallWrapper();

    public static synchronized CyWallWrapper getInstance() {
        CyWallWrapper cyWallWrapper;
        synchronized (CyWallWrapper.class) {
            cyWallWrapper = mInstance;
        }
        return cyWallWrapper;
    }

    public native String[] getSupportedTlsCipherSuites();

    public native String getTlsConnectionCipherSuite(int i);

    public native String getTlsConnectionProtocol(int i);

    public int initCyWall(Context context, String str) {
        return initialize(new ContextWrapper(context), context.getFilesDir().getAbsolutePath(), str);
    }

    public native int initialize(ContextWrapper contextWrapper, String str, String str2);

    public boolean isTLSClosed() {
        return tlsUsing() == 0;
    }

    public native int release();

    public native int reset();

    public native CyWallSetupResult setup();

    public native int tlsClose(int i);

    public native ConnectionInfoObject tlsConnect(String str, int i, int i2);

    public native boolean tlsIsClosed(int i);

    public native byte[] tlsRead(int i, int i2);

    public native int tlsUsing();

    public native int tlsWrite(int i, byte[] bArr);

    public void waitTLSAvalible() {
        long currentTimeMillis = System.currentTimeMillis() + 12000;
        while (System.currentTimeMillis() < currentTimeMillis && tlsUsing() == 0) {
            try {
                Thread.sleep(50L);
            } catch (InterruptedException unused) {
                return;
            }
        }
    }
}
