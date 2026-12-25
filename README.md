# 随行 · 长安 UNI-V 数字钥匙

> 一个给长安汽车账号用的独立个人用车客户端：原生界面、原生 3D 车模、桌面小组件，以及基于 BLE GATT 的数字钥匙直连与近车自动解锁 / 离车自动上锁。

- **当前版本**：v5.2.9（versionCode 155）
- **应用显示名**：随行
- **包名**：`com.changan.carctrl`（长期不变 —— 覆盖安装才不丢登录态与本机数字钥匙）
- **界面语言**：Kotlin + Jetpack Compose（无 WebView、无 H5 承载）
- **渲染内核**：C++17 / NDK + OpenGL ES 3.0
- **工程形态**：`Suixing-Key` 自包含仓库，不依赖外部目录

> 逐版改动见 [CHANGELOG.md](./CHANGELOG.md)，构建细节见 [docs/BUILD.md](./docs/BUILD.md)。

本项目为个人自用工具，与长安汽车及其关联公司无隶属或授权关系。

---

## 一处真源，三层分工

界面、3D、业务三条线各自有唯一入口，避免同一逻辑写两遍：

| 层 | 位置 | 职责 |
|---|---|---|
| 表现层 | `android/app/src/main/kotlin/com/changan/carctrl/ui/` | Compose 页面、导航、主题令牌、状态流 |
| 渲染层 | `kotlin/.../gl/SxGlView.kt` + `cpp/` | GLB 解析、车身漆面、玻璃、车牌贴图、车况联动姿态 |
| 业务层 | `android/app/src/main/java/` | 云端签名请求、指令下发、BLE 数字钥匙协议栈、小组件广播 |

设计语言只有一套：冷白底 `#F4F6FB`、18–22dp 圆角、1dp `#E4E9F2` 描边、主色 `#0A84FF`、三级文字色 `#12161D / #3A4553 / #77818F`。图标全部手绘线性（Canvas 路径，1.7dp 圆头描边），不用 Unicode 符号充当图标。

---

## 功能

**车况**：续航与油量（升 + 百分比 + 按油箱容量换算的满油续航）、里程、胎压俯视四轮、门窗/灯光/引擎/后备箱开合、座舱气候、体检评分、充电状态（混动）、车模实时联动（开哪扇门、哪扇窗，车模同步）。

**控车**：车门、车窗、尾门、灯光、鸣笛寻车、空调全协议（自动/制冷/制热/通风 + 18~32℃ + 1~8 档风量）、远程拍照。指令 RSA-OAEP 加密下发，按车辆能力码过滤不可用项，链路一律带硬超时（建链 36s / 指令 25s），界面不会无限等待。

**双通道路由**：右上角一键切换「云端 ⇄ / 蓝牙 ⇄」。云端正弦走网关，蓝牙走本地 GATT 直连；断链按 3s→30s 退避重连，WiFi 稳定时停探测省电。

**3D 车模**：按 `seriesCode / carUniqueCode / carConfCode` 自动匹配 10 款车型 GLB；自研 glTF 解析 + GL 渲染，车窗玻璃加深不透明度以体现升降状态，车牌按真牌比例（440×140mm）贴合车头安装位，车漆可选，视角水平限位（看不到车尾穿模），后视镜随锁车状态折合，手指拖拽方向与直觉一致且不带动页面滚动。

**数字钥匙**：云端自助签发 / 认领 / 下载，Keystore AES-GCM 落盘，纯 Java 协议栈（139 组向量与原生库逐字节对齐）；地址池直连 + 扫描候选发现，不写死车机 MAC；近车自动解锁 / 离车自动上锁，下发前先读车端锁状态去重。

**远程相册**：车外 / 车内分段，多页聚合拉取（单次最多 1000 条，标题显示已扫条数），按拍摄任务分组并按日期归类；组内固定 2×2 方位格（前视 / 左视 / 右视 / 后视），缺位显示「未拍」而非错位补图。

**桌面小组件**：四套尺寸 —— 车况与车控 · 大卡（4×4）、一键启动 · 迷你（2×2）、四键快捷 · 横条（4×2）、座舱空调 · 温度（4×2）。全部为标准系统 AppWidget，走 Android 通用添加面板，不依赖任何厂商私有接口，小米 / OPPO / vivo / 原生 Android 均可添加与缩放。大卡为 2×3 六键（解锁 / 锁车 / 启动 / 熄火 / 尾门 / 寻车），内容垂直居中，大卡与横条配置真实卡片预览图（`previewImage`），选择器里能直接看到成品样式；点击即发指令，不跳 App。

**应用内更新**：读取仓库内 [`update/update.json`](./update/update.json) 比对版本，命中新版本后下载安装包、校验 SHA-256 再交系统安装器；启动静默检查（六小时节流），「我的 → 关于」可手动检查。清单多源（jsDelivr 优先、raw 兜底），下载支持 Release 资产的跨域跳转。

**能力边界**：本项目定位为远程 + 近场控车与无感解锁，**不含无钥匙启动（车内一键点火）**。数字钥匙可正常签发、下载并导入，门锁、车窗、尾门、寻车、灯光、空调均可下发并收到车辆确认；启动通道指令发出后车端不响应，该权限只能由车厂签发体系给出，端侧绕不过，因此不作为本项目能力承诺。近场蓝牙通道只支持解锁 / 上锁 / 降窗 / 升窗 / 寻车 / 开尾门 / 关尾门 7 条指令，其余指令请切到云端通道。

---

## 目录

| 路径 | 说明 | 入库 |
|---|---|---|
| `android/app/src/main/kotlin/` | Compose 界面 + GL 视图（表现层、渲染层） | ✅ |
| `android/app/src/main/cpp/` | glTF/GLB 解析与 GL 渲染（C++17） | ✅ |
| `android/app/src/main/java/` | 云端业务、BLE 数字钥匙、小组件 | ✅ |
| `android/app/src/main/res/` | 布局、drawable、主题、四套小组件资源 | ✅ |
| `android/app/build.gradle.kts` | 版本号唯一出处 | ✅ |
| `web/3D/` | 3D 车型库（glb，按 VIN 自动选型） | ✅ |
| `web/3D/*.glb` | 10 款车型模型 | ✅ |
| `web/API.md` | 云端接口与认证说明（路径、认证、字段全公开，凭证除外） | ✅ |
| `update/update.json` | 应用内更新的版本清单（公开可读，发布时按产物回填） | ✅ |
| `docs/` | 构建、安装、安全、协作规范 | ✅ |
| `tools/` | 构建发布、资源准备、存档回退、LOGO 生成、规范自检 | ✅ |
| `.github/workflows/` | 自动构建发布（tag 触发，用维护者证书签名） | ✅ |
| `dist/` | 本机交付归档（发布流水线的本地副本，不入库；在线产物在 Releases） | 本地 |
| `local/` | SDK、签名密钥、应用凭证、原生伴生库 | 部分 |

第三方蓝牙安全组件（`libdkcore.so` / `libcywall_wrapper.so`）按二进制分发，源码不在本仓库；其 JNI 门面类保留原始命名空间，因为原生库通过 `RegisterNatives` 按全限定类名绑定，重命名会在运行期绑定失败。日常蓝牙控车使用纯 Java 协议栈（`engine.protocol.*`），不依赖这些二进制。

---

## 构建

需要 JDK 17、Android SDK（`platforms;android-37` / `build-tools;37.0.0`）、NDK `27.3.13750724`、CMake `3.31.6`，以及签名密钥（`local/signing/carctrl.jks`）与接口凭证（`local/keys/appkeys.json`）：

```powershell
pwsh -File tools\prepare-assets.ps1                     # 把 web/ 与 local/native/ 铺到打包目录
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot'
gradle -p android :app:assembleRelease
adb install -r android\app\build\outputs\apk\release\app-release.apk
```

签名口令不在源码里：本地放 `local/signing/keystore.properties`（`storeFile / storePassword / keyAlias / keyPassword`），也可以改用环境变量 `SX_STORE_PASSWORD`、`SX_KEY_PASSWORD`、`SX_KEY_ALIAS`、`SX_KEYSTORE`。

发布一条命令走完「校验 CHANGELOG → 归档 APK → 提交 → 打 tag → 推送」：

```powershell
pwsh -File tools\publish.ps1 -VerName 5.2.7 -VerCode 153
```

也可以交给 GitHub Actions：打 tag（`v5.2.7`）即自动编译、用维护者证书签名、创建 Release、回填 `update/update.json`；证书与口令只存在于仓库 Secrets（`KEYSTORE_BASE64` / `STORE_PASSWORD` / `KEY_PASSWORD` / `APPKEYS_JSON`），构建机用完即销毁，日志与产物都不含密钥。手动触发在 Actions → Android Release → Run workflow。

规范自检（编码规范、单行长度棘轮、密钥未入库、样式令牌、CHANGELOG 格式）：

```powershell
pwsh -File tools\sdd-check.ps1
```

脚本必须用 PowerShell 7（`pwsh`）；Windows PowerShell 5.1 会因中文编码解析失败。

**不要用 `adb install -r -d` 降级安装**：MIUI 会卸载应用并清空登录态、KeyStore 钥匙与本地设置。

---

## 版本与回退

- 版本号只在 `android/app/build.gradle.kts` 改；无大功能变动不升主次版本。
- 每次发布：`CHANGELOG.md` 顶部加一条 `## vX.Y.Z（versionCode N，标题）` → APK 归档 `dist/` → `tools\checkpoint.ps1` 打 tag → 推送。
- 回退：`pwsh -File tools\rollback.ps1 -Ref v5.2.4`，详见 [docs/版本存档与回退.md](./docs/版本存档与回退.md)。

---

## 文档

- [web/API.md](./web/API.md) —— 云端接口与认证：四类通道、路径、请求头、RSA 信封、18 条指令表、OSTSP 签名与 mTLS 下载流程（可对接级，凭证以占位符呈现）
- [docs/BUILD.md](./docs/BUILD.md) —— 构建环境、本地依赖、版本递增与验收清单
- [docs/安装说明.md](./docs/安装说明.md) —— 真机安装与首次使用
- [docs/设计规范.md](./docs/设计规范.md) —— 设计令牌、版式阶梯、组件表与桌面小组件视觉
- [docs/SECURITY.md](./docs/SECURITY.md) —— 凭证与钥匙安全红线
- [docs/CONTRIBUTING.md](./docs/CONTRIBUTING.md) —— 分支、提交与单一真源约定
- [docs/版本存档与回退.md](./docs/版本存档与回退.md) —— 存档、发布、回退
- [docs/蓝牙长效连接方案.md](./docs/蓝牙长效连接方案.md) —— 在场判据、连接保活与退避重连
- [docs/蓝牙钥匙地址发现与跨手机连接方案.md](./docs/蓝牙钥匙地址发现与跨手机连接方案.md) —— 地址池直连与换机迁移
- [CHANGELOG.md](./CHANGELOG.md) —— 版本演进

> 安全红线：数字钥匙、钥匙串、账号 token、手机号、控车码、签名 keystore 与应用凭证一律不入 Git。

---

## 使用须知

- 本应用由个人独立开发与维护，与长安汽车及其关联公司、经销商**不存在隶属、合作、代理或授权关系**，不是官方客户端，也不代表官方立场。
- 登录使用本人已在「长安引力域」注册并绑定车辆的手机号，或通过官方 App 扫码授权；登录凭据只留在本机应用私有目录，不做任何上传。
- 远程控车依赖车辆、云端与网络状态，可能失败、延迟或状态不同步。请勿把本应用当作唯一控车手段，安全场景一律以随车钥匙与现场判断为准。
- 仅供个人学习研究与自己名下车辆使用；不得用于商业运营、代客控车、批量操作或规避平台风控，不得把安装包二次打包后分发或售卖。
- 「长安」「引力域」等名称、标识与车型外观相关权利归其权利人所有，本项目仅在描述兼容性时提及。

完整的条款文本见应用内「登录 → 用户协议与免责声明」，仓库侧见 [DISCLAIMER.md](./DISCLAIMER.md)。

## 开源许可

源码以 **MIT** 许可公开，见 [LICENSE](./LICENSE)：可自由阅读、修改并用于个人学习，再分发时保留版权声明与许可文本。

需要注意许可的边界：MIT 只覆盖本仓库的代码，**不授予**官方接口的访问资格、账号权限，也不授予任何商标使用权；仓库内的车型模型、图标与随包分发的第三方原生组件遵循各自许可，数字钥匙相关原生组件仅随应用一起使用，不单独授权。

## 隐私与数据

- 不接入第三方统计、广告或崩溃上报 SDK，不做埋点。
- 车况、轨迹等数据只在本机展示与缓存；日志默认写本机，且不记录手机号、验证码、钥匙材料与完整令牌。
- 卸载应用即清除本机凭据与缓存；仓库与 Release 中不含任何账号、车辆标识、签名证书或应用凭证。