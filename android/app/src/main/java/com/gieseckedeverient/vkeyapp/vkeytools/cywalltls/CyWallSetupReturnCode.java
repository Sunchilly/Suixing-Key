/**
 * CyWall TLS 门面：按原生库 RegisterNatives 约定的全限定类名与签名做 JNI 绑定声明。
 * ------------------------------------------------------------
 * 本类只承载 JNI 方法签名与少量值对象；TLS 握手、密钥协商与证书校验全部在
 * libcywall_wrapper.so 内完成，本仓库不包含该原生库。
 * 类名与包名由原生侧按全限定名绑定，改动会导致运行期绑定失败，请勿重命名。
 */
package com.gieseckedeverient.vkeyapp.vkeytools.cywalltls;

public enum CyWallSetupReturnCode {
    RegisterSuccess,
    RegisterSuccessLicenseAboutToExpire,
    RegisterFailure,
    CheckIntegritySuccess,
    CheckIntegritySuccessLicenseAboutToExpire,
    CheckIntegritySuccessReRegistrationHappened,
    CheckIntegrityFailure
}
