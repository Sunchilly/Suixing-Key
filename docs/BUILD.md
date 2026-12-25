# 构建与发布指南

> 适用于 v5.x 的 **Gradle + Kotlin/Compose + C++/NDK** 工程形态。历史版本（v4.9.x 及以前）的 `aapt2 + javac + d8` 手工打包流程已废弃，不再维护。

## 1. 环境要求

| 依赖 | 要求 | 说明 |
|---|---|---|
| JDK | 17（`C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot`） | 系统 `JAVA_HOME` 指向更高版本时 D8 会崩，脚本与命令都显式指定 17 |
| Gradle | 9.5（本机 wrapper dist 已就绪） | 通过 `gradle.bat -p android :app:assembleRelease` 调用 |
| Android SDK | `local/android-sdk`（build-tools 34、platform 34） | 缺 `local.properties` 时用 `ANDROID_SDK_ROOT` 指过去 |
| NDK / CMake | 随 AGP 安装 | 编译 `cpp/` 下的 glTF 解析与 GL 渲染 |
| 签名密钥 | `local/signing/carctrl.jks`（alias `carctrl`） | 密码见 `local/`，**不入 Git** |
| 接口凭证 | `local/keys/appkeys.json` | 构建时复制为 `assets/appkeys.json`；缺失则云端接口不可用 |
| 原生伴生库 | `local/native/libs/arm64-v8a/{libcywall_wrapper.so,libdkcore.so,libc++_shared.so}` | 数字钥匙 TLS 通道用，源码不在本仓库 |
| CyWall 许可 | `local/native/assets/*.cywall` | 由车厂/模组方签发，随车生命周期有效 |

新机器恢复工作区：把上表后五项放回 `local/` 对应路径即可，无需任何旧工程目录。

## 2. 构建

```powershell
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot'
& 'C:\Users\<你>\.gradle\wrapper\dists\gradle-9.5.0-bin\<hash>\gradle-9.5.0\bin\gradle.bat' `
    -p android :app:assembleRelease --console=plain
```

产物：`android/app/build/outputs/apk/release/app-release.apk`（arm64-v8a）。

两点注意：

1. **不要用 `Select-Object -First N` 截断 gradle 输出**，管道提前关闭会杀掉进程，原生库可能没重编，装上去还是旧日志格式；要看结尾用 `Select-Object -Last N`。
2. **不要用 `adb install -r -d` 降级安装**，MIUI 会卸载应用并清空登录态、Keystore 钥匙与本地设置。

## 3. 版本号

唯一出处是 `android/app/build.gradle.kts` 的 `versionCode` / `versionName`。

- 无大功能变动不升主次版本，只加修订号（5.2.4 → 5.2.5）。
- `versionCode` 必须严格递增，否则覆盖安装会「版本倒退」被系统拒绝。
- 应用内「我的」页显示的版本号读的就是这里，改完必须重装确认。

## 4. 发布一条命令

```powershell
pwsh -File tools\publish.ps1 -VerName 5.2.5 -VerCode 151
```

脚本按顺序做：校验 CHANGELOG 顶部有对应版本条目 → 构建 → 归档 `dist\随行-UNI-V-v5.2.5.apk` → `git add/commit` → 打 tag `v5.2.5` → 推送 `origin`。

发布前必须先在 `CHANGELOG.md` 顶部写好：

```markdown
## v5.2.5（versionCode 151，一句话标题）
```

## 5. 规范自检

```powershell
pwsh -File tools\sdd-check.ps1
```

检查项：CHANGELOG 格式、APK 已归档、Java 单行长度棘轮、无遗留 `TODO`、密钥未入库、设计令牌与描边/内联样式上限。

**所有 `.ps1` 脚本必须用 PowerShell 7（`pwsh`）**，Windows PowerShell 5.1 会因中文编码解析失败。

## 6. 真机安装与日志

```powershell
adb install -r dist\随行-UNI-V-v5.2.5.apk
adb shell am start -n com.changan.carctrl/.ui.NativeMainActivity
adb logcat -c; adb logcat | Select-String 'sxgl|sxgltf|sxphoto|CarWidget|CarCtrl'
```

常用诊断：

- 3D 首帧：`sxgltf` 打节点/网格/材质数与漆件、后视镜件明细
- 相册：`sxphoto` 打聚合条数、翻页数与车内识别数
- 小组件：`CarWidget` 打渲染失败与指令下发
- 蓝牙：`CarCtrlScan`（扫描）、`CarCtrlBle`（链路与认证）

## 7. 验收清单

- [ ] `pwsh -File tools\sdd-check.ps1` 全绿
- [ ] `dist\随行-UNI-V-vX.Y.Z.apk` 已归档，体积与构建输出一致
- [ ] APK 内不含钥匙材料（`chan_key*`、`*.vk1`、`session_seed.json`）、`.cywall` 许可、签名密钥、明文 token
- [ ] 应用内「我的」页版本号与 `build.gradle.kts` 一致
- [ ] 车况 / 控车 / 3D 联动 / 相册 / 小组件 五项在真机点过
- [ ] CHANGELOG 条目、tag、dist 文件三者版本号一致

## 8. 本地依赖不入库

`.gitignore` 已忽略整个 `local/`（SDK、签名密钥、`appkeys.json`、原生库、许可文件）与 `dist/`。

> 生成的 APK 内含应用凭证，**不可外发**；`assets/appkeys.example.json` 是空模板，可入库。
