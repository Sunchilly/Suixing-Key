# 随行 Release 混淆规则
#
# 说明：这里只保留「运行时必须靠名字找到」的类与成员，其余允许 R8 压缩与重命名。
# 关键约束有三类：
#   1. 系统按清单里的类名反射实例化组件（Activity / Service / 广播 / 桌面小组件 / Provider）；
#   2. 原生库用 RegisterNatives 与 JNI 方法名绑定，类名与方法签名不能变；
#   3. 钥匙链路里的加密工具类是按字符串反射定位的（见 EngineSelfTest 的 DK_CLASS）。

# ---- 1. 系统实例化的组件 ----
-keep public class com.changan.carctrl.ui.NativeMainActivity { *; }
-keep class * extends android.app.Activity
-keep class * extends android.app.Service
-keep class * extends android.content.BroadcastReceiver
-keep class * extends android.content.ContentProvider
-keep class * extends android.appwidget.AppWidgetProvider
-keep class com.changan.carctrl.Widget* { *; }

# ---- 2. JNI 绑定 ----
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keep class com.changan.carctrl.engine.cywall.** { *; }
-keep class com.changan.carctrl.key.** { *; }
-keep class com.changan.carctrl.gl.** { *; }
-keep class com.changan.carctrl.cloud.** { *; }

# ---- 3. 按字符串反射定位的钥匙工具类（类名、方法名、构造器都要在）----
# 这三处包名是原生库 RegisterNatives 与静态 JNI 符号里写死的前缀，
# 类名或方法名一旦被 R8 改动，运行时会 NoSuchMethodError / UnsatisfiedLinkError。
-keep class com.changan.carctrl.keynative.** { *; }
-keep class com.changan.carctrl.keytls.nativebridge.** { *; }
-keep class com.changan.carctrl.keys.core.** { *; }

# 反射调用需要保留泛型签名与注解信息
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes InnerClasses
-keepattributes EnclosingMethod

# 保留枚举的 values()/valueOf()（账号、通道、状态枚举在 JSON 里按名字出现）
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# 不打印 R8 的缺类告警，但保留可读的映射文件便于排查
-dontwarn org.json.**
-dontwarn javax.annotation.**
