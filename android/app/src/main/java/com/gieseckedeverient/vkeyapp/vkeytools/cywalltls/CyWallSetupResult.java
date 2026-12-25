/**
 * CyWall TLS 门面：按原生库 RegisterNatives 约定的全限定类名与签名做 JNI 绑定声明。
 * ------------------------------------------------------------
 * 本类只承载 JNI 方法签名与少量值对象；TLS 握手、密钥协商与证书校验全部在
 * libcywall_wrapper.so 内完成，本仓库不包含该原生库。
 * 类名与包名由原生侧按全限定名绑定，改动会导致运行期绑定失败，请勿重命名。
 */
package com.gieseckedeverient.vkeyapp.vkeytools.cywalltls;

public final class CyWallSetupResult {
    private final String cywallId;
    private final Integer error;
    private final CyWallSetupReturnCode returnCode;
    private final boolean rootStatus;

    public CyWallSetupResult(CyWallSetupReturnCode cyWallSetupReturnCode, boolean z, String str, Integer num) {
        this.returnCode = cyWallSetupReturnCode;
        this.rootStatus = z;
        this.cywallId = str;
        this.error = num;
    }

    public String getCywallId() {
        return this.cywallId;
    }

    public Integer getError() {
        return this.error;
    }

    public CyWallSetupReturnCode getReturnCode() {
        return this.returnCode;
    }

    public boolean getRootStatus() {
        return this.rootStatus;
    }

    public String toString() {
        return "CyWallSetupResult(rc=" + this.returnCode + ", root=" + this.rootStatus + ", cywallId=" + this.cywallId + ", err=" + this.error + ")";
    }
}
