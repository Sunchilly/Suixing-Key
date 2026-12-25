/**
 * CyWall TLS 门面：按原生库 RegisterNatives 约定的全限定类名与签名做 JNI 绑定声明。
 * ------------------------------------------------------------
 * 本类只承载 JNI 方法签名与少量值对象；TLS 握手、密钥协商与证书校验全部在
 * libcywall_wrapper.so 内完成，本仓库不包含该原生库。
 * 类名与包名由原生侧按全限定名绑定，改动会导致运行期绑定失败，请勿重命名。
 */
package com.gieseckedeverient.vkeyapp.vkeytools.cywalltls.tls;

public final class ConnectionInfoObject {
    private final String peerCertificate;
    private final int socketDescriptor;

    public ConnectionInfoObject(int i, String str) {
        this.socketDescriptor = i;
        this.peerCertificate = str;
    }

    public String getPeerCertificate() {
        return this.peerCertificate;
    }

    public int getSocketDescriptor() {
        return this.socketDescriptor;
    }

    public String toString() {
        StringBuilder sb = new StringBuilder("Conn(fd=");
        sb.append(this.socketDescriptor);
        sb.append(", certLen=");
        String str = this.peerCertificate;
        sb.append(str == null ? -1 : str.length());
        sb.append(")");
        return sb.toString();
    }
}
