# 更新记录

版本号规则：`v主.次.修订（versionCode N，标题）`；每次发布都同步归档 APK 到 `dist/`，并用 `tools\checkpoint.ps1` 打 tag。

> 本文件按版本降序收录 v1.0.0（versionCode 1，原编号 v1.0）至当前版本的全部改动，是发布口径的唯一来源。
> 每条记录统一四段：改动要点、产物、真机验证、已知边界；只有归档 APK 而无变更留存的版本标注「归档占位」，不臆造内容。
> 全文件按项目安全红线脱敏：账号与车辆标识、蓝牙 MAC、钥匙材料、应用凭证、控车码、本机路径一律不写入。

## v5.2.12（versionCode 165，无感控车稳定性与自助保活）
- 座舱气候上移：空调卡片从页面下部挪到「车况速览」之上，进车况页先看到温度、模式与风量，不用往下翻
- 离车不落锁修复：上锁判定改为多信号交叉——链路在、信号够强才算「人在附近」；链路假死（没断开但人已走）由「最后一次确认为在场」的时间戳兜底。发动机运行中一律不执行解锁与上锁，熄火后离开约 90 秒且仍未落锁才下发上锁
- 后台复活链复原：三个复位入口此前被置空，服务被系统回收后没有任何自动恢复途径，必须手动拨一次开关才回来。现恢复为闹钟自检（15 分钟一轮）+ 打开应用自愈 + 开机广播，三条路径任一生效即可
- 上锁失败不再等 10 分钟：失败改为 60 秒后即可重试，只有成功才进长冷却
- 电池白名单内嵌到应用：普通用户装完即可在「无感控车 → 后台保活」点一下，由系统弹窗授权后台运行；打开感应开关时若未加白会自动引导一次（只问一次），冷启动检测到仍未加白再补问一次。装机即用，不需要连电脑
- 自启动引导：已加白后同一行变为「自启动」入口，直接跳到厂商的自启动管理页，不再让人自己找路径
- 连 WiFi 时的在场刷新（同版本重打包追加）：连上稳定 WiFi 后走省电分支，该分支此前既不刷新「最后确认在场」时间戳，也不更新链路信号，车停在旁边、人还坐在车里时会被离车兜底当成已走开。现改为只要链路仍在维持，就同步刷新在场证据；链路保不住才进入离车判定
- 文档口径修正（同版本重打包追加）：建链预算按常量真实语义写成分层口径（纯建链路径 36s 含扫描/候选/认证，控车 25s），修掉两处文档自相矛盾的 25s 写法；RSSI 负数门槛改用文字描述并配强度三档表，去掉容易看反的比较符号；表格内数值区间改用连接号，避免被渲染成删除线
- 产物：`dist\随行-UNI-V-v5.2.12.apk`（39,280,014 字节，sha256 `89aadfa9f3193c0be13115d248ec23b6f27c8676c256b94b213398cf3dd2ce5a`，签名 `CN=CarCtrl`；同日按上述两条补丁重打包，版本号与 versionCode 不变）
- 真机验证（小米 11 Pro / M2102K1AC，版本号 5.2.12 / versionCode 165）：空调卡片位于车况速览之上；两个感应开关开着但服务不在时，冷启动后服务自动拉起；「后台保活」未加白时红字提示并可跳系统省电策略页，加白后转为「自启动」入口。重打包追加的两条只做编译验证（WiFi 分支刷新属后台判定，需在车旁连家庭 WiFi 长时间停放观察）
- 关于着车：启动权限写在钥匙签发记录里，由车厂体系控制，客户端侧没有这条通道。上车即走的做法是把原厂实体钥匙放在车内固定位置（手套箱 / 扶手箱 / 中控储物格），本应用负责走近解锁、走远落锁；钥匙留车内等于主动让出一道物理防线，请按停车环境权衡

## v5.2.11（versionCode 164，钥匙通道复原与工程收口）
- 钥匙申请恢复：钥匙通道的原生组件此前处于「能加载、调不通」的半残状态——初始化返回成功，但每个方法在运行期都找不到实现，界面只报一句「钥匙缺失或已到期」，看不出真正原因。现在按当前接口约定把组件重新做了一遍，绑定关系逐条校准，申请 → 签发 → 导入全链一次跑通，卡片恢复「已开通」
- 就绪判定拆成两步：原来「组件加载成功」就等于「组件可用」，加载过但实际调不通时界面照样显示已就绪，一点就报错。现在加载与实测分开判，后者不通过就不上报成功
- 修掉启动即退出：混淆规则与组件绑定名单没同步，门面类的原生方法被裁掉，初始化抛错后进程跟着退出，崩在渲染线程上，看起来像三维车模的问题。规则补齐后连续冷启动稳定
- 组件命名空间归拢：钥匙相关的门面、工具与核心库统一进项目自有命名空间，产物里不再残留任何外部工程标识；打包目录与真源目录同步，避免下次准备资源时把旧件铺回来
- 日志收口：排查期强制打开详细日志的临时开关收回；协议响应正文降为调试级；设备标识不再落日志，车机地址与序列号维持脱敏，只留首尾
- 产物：`dist\随行-UNI-V-v5.2.11.apk`（39,278,026 字节，sha256 `51213c0ab1493752dc755962a1b7fa1c71f949448b0b3212a64d87beafbc857d`，签名 `CN=CarCtrl`）
- 真机验证（小米 11 Pro / M2102K1AC，版本号显示 5.2.11 / versionCode 164）：冷启动正常；钥匙门面初始化返回成功、完整性校验与设备身份校验均通过；申请 → 对账 → 签发 → 导入全链跑通，卡片「已开通」；单元测试通过；日志中无设备标识与车机地址明文
- 已知边界（能力）：**控车可用，车内一键启动不可用**。启动通道指令发出后连错误码都不回，属车端未对该钥匙开放启动通道，该权限只在签发记录层面，端侧构造帧绕不过。本项目定位为远程 + 近场控车与无感解锁，不含无钥匙启动

## v5.2.10（versionCode 158，统一手机号登录、近场控车裁剪与钥匙自助申请修复）
- 登录方式收敛为一种：删掉扫码登录整段（含入口、分段控件、扫码卡片与相关页面状态），只保留手机号 + 验证码。登录一次即同时具备车况、控车、钥匙申请的权限，不再为下载钥匙单独登录
- 车况页「获取失败」修复：数据其实一直有返回，是页面判定要求返回体带成功标志，而车况接口的两个分支都没写该字段，拿到数据也判失败。补齐后车况页恢复（油量、续航、里程、车锁/发动机状态正常刷新）
- 钥匙申请不再二次登录：钥匙通道的独立登录接口长期返回服务异常，令牌从未落盘，导致已登录用户被推回登录页。改为钥匙申请优先用钥匙通道令牌、缺失则复用账号登录态，实测申请受理、签发完成、本地导入一次跑通，卡片变为「已开通」
- 进控车页自动申请蓝牙权限：此前全项目没有任何一处主动请求蓝牙权限，只能去系统设置里手动开。现在进入控车页时缺权限会直接弹系统授权框
- 近场控车只留能用的按钮：蓝牙通道实际支持 7 条指令（解锁、上锁、降窗、升窗、寻车、开尾门、关尾门），原来 14 个按钮在蓝牙通道下大半点不动。现在按当前通道过滤，云端通道仍保留全部
- 控车卡片头部收纳通道切换：原来标题右侧单独一个通道胶囊、卡片里又写一遍「通道」，两处重复。现在胶囊收进卡片头部右侧，标题随通道变「近场控车 / 远程控车」
- 「蓝牙数字钥匙」卡片重排：标题右侧只留「已开通 / 未开通」，往下依次是连接状态条、车机蓝牙地址行、状态说明，下载／更新按钮改为底部整行主操作，不再挤在两行中间
- 隐私脱敏：界面不再显示车机蓝牙地址明文，日志里的车机地址、已配对候选、历史连接候选一律打码，只保留末两位
- 蓝牙控车被云端顶掉：控车页按钮原来只走云端，压根没读通道偏好，界面上写着「蓝牙」、实际指令全从网上走。现在通道为「蓝牙」且指令支持直连时先走蓝牙钥匙；失败不静默改云端，把失败原因交回页面由用户决定
- 两条链路引擎不一致：云端下载走原生库，蓝牙侧因探针没就绪退到纯 Java，两套引擎写出来的钥匙材料互不认。改成云端原生初始化成功后把结论落盘，蓝牙侧下次初始化立即升级到原生。真机日志已从「Java 回落」变成原生引擎
- 「蓝牙数字钥匙」卡片新增连接状态栏：4 种状态（绿点已连接／蓝点认证中／黄点车在附近但未连接／红点「绑定的可能不是车机」），2 秒轮询，右侧直接给「配对／连接中／已连」，不用再猜蓝牙到底通没通
- 修「已配对耳机被当成车机」：系统配对列表里耳机类设备原来能被误选成车机地址并写入。现在每项带车机判定标记、非车机灰字标注，误绑时红点告警并可一键清除
- 修「清除绑定清不干净」：原来只删偏好里的地址，引擎内存里的目标地址还在，清完下一个请求又按旧地址连、看起来像自己绑回去了。现在连内存目标一起清
- 车机地址选择弹窗重做：分「附近车机（自动搜索）→ 云端档案地址 → 系统已配对设备 → 手填」，附近车机区分「可连地址」与「广播地址·不可连」，并给出搜索结论文案
- 建链增加定向唤醒兜底：直连被拒时，先按已绑地址做一次定向扫描把车机叫醒，命中后立刻重连一次，而不是只做无脑重试
- 修正「车机不广播」的错误口径：车机确实在广播，但广播源是未解析的随机私有地址、不可连接；直连必须用绑定过的地址
- 界面精简：顶部去掉重复的应用名标签，只留页面标题；连接状态栏从页面顶部移入「蓝牙数字钥匙」卡片
- 产物：`dist\随行-UNI-V-v5.2.10.apk`（39,266,570 字节，sha256 `c937305d82c0f3ec6a22de1d3a3d3292862780adad50565c88bccf69e2a104b3`，签名 `CN=CarCtrl`）
- 真机验证（小米 11 Pro / M2102K1AC，版本号显示 5.2.10 / versionCode 158）：登录页只剩手机号 + 验证码，登录后车况页正常出数；控车页标题随通道变「近场控车 / 远程控车」，蓝牙通道只显示 7 个按钮；「已开通」状态下点解锁、上锁均收到车辆确认，界面显示「车机已连接 · 已通过数字钥匙认证，指令直连下发」；卡片与日志中的车机地址均已打码
- 已知边界：车机休眠后建链一律被拒（控制器层已连上、ATT 层被驳回），此时任何应用都拿不到结果，需车辆进入可连接窗口；首次仍需绑定一次车机地址
- 已知边界（能力）：**控车可用，车内一键启动不可用**。申请时已按完整权限位（含启动权限）提交，服务端受理成功、钥匙下载正常，门锁/车窗/尾门/寻车/闪灯/鸣笛/空调均可下发并收到车辆确认；但启动通道指令发出后连错误码都不回，说明车端未对该钥匙开放启动通道。该权限属签发记录层面，只能来自车厂云端签发体系，端侧构造帧绕不过，故本项目定位为远程 + 近场控车与无感解锁，不含无钥匙启动
## v5.2.9（versionCode 155，小组件点击直达与登录重做，包体收缩 15%）
- 小组件点击直达，不再跳应用：四个样式的按钮全部是广播 PendingIntent，这次把卡片标题与根空白区域也绑成「刷新车况」，桌面没有兜底点击可走。实测点大卡「锁车」后前台仍是桌面（`topResumedActivity=com.miui.home`），状态栏文字变「锁车 · 蓝牙下发中…」，指令直接下发
- 小组件不再停更：新增 `WidgetTick`，用 `AlarmManager.setAndAllowWhileIdle` 每 15 分钟唤醒一次（Doze 下系统也会放行），拉一次车况、写缓存、重绘四种样式；`onEnabled/onDisabled` 自动排/撤闹钟，`BootReceiver` 在开机与覆盖安装后补排。原来四种样式各自在 `onUpdate` 里拉一次车况，同屏三张卡会同时发三次请求，现在合并成一次
- 登录页重做：品牌位 + 「登录随行」+ 一句说明 + 分段控件（短信 / 扫码）+ 卡片表单 + 协议勾选，全部沿用 22dp 大卡与品牌蓝单色强调。手机号一栏明确写「需为引力域注册号码」，验证码行改成输入框 + 独立「获取验证码」按钮（60 秒倒计时），未勾选协议时登录按钮保持不可用
- 新增 `LegalPage`：应用内「用户协议与免责声明」+ 开源许可，八条正文（性质、凭据、风险、责任、范围、商标、隐私、变更），登录页底部同时露出一句独立开发声明
- 仓库补齐协议文件：新增 `LICENSE`（MIT）与 `DISCLAIMER.md`，README 增加「使用须知 / 开源许可 / 隐私与数据」三节，并写明 MIT 不授予接口访问资格与商标使用权
- 包体收紧：开启 R8 代码压缩与资源收缩（`proguard-android-optimize.txt` + `proguard-rules.pro` 保留组件、JNI、钥匙反射类），`classes.dex` 由 7.17 MB 降到 1.15 MB（单 dex），整包 **45,968,990 → 39,259,686 字节（-14.6%）**，功能未减
- 体积的剩余大头与边界：`libcywall_wrapper.so` 22 MB 已 strip，体积集中在 `.rodata` 静态数据段（钥匙链路必需，删了就没有数字钥匙），无法继续压；10 个车型模型 13 MB 属于多车型外观功能，本轮保留
- 后台低耗心跳仍在：近车自动解锁按 60 秒一轮扫描（可调），断开走 3→5→8→12→18→25→30 秒退避，5 分钟会话到期就地续期，断开 90 秒触发离车复核，配 `AlarmManager` 自愈与前台服务；小组件心跳是独立的一条 15 分钟闹钟，两者互不占用
- 产物：`dist/随行-UNI-V-v5.2.9.apk`（39,259,686 字节，arm64-v8a，SHA-256 `a93c0c50…dc339ca`），GitHub Release 资产同名；云端 run 51734288260 全绿，`update/update.json` 已回填真实 size 与 sha256
- 真机已验证（192.168.1.13:39513）：覆盖安装后车况页（车模 / 车牌 / 油量续航 / 平均油耗）正常；桌面大卡与横条数据刷新到当次时间，点标题不跳应用、点锁车直发；登录页新版式与协议页渲染正常，协议内容完整可滚
- 已知边界：R8 后若某个入口出现类找不到，可对该包加 `-dontobfuscate` 重出；小米/OPPO 需在「自启动」与电池白名单里放行，否则 15 分钟心跳会被系统掐断（这是 ROM 策略，应用侧无法绕过）
## v5.2.8（versionCode 154，登录改原生，彻底去掉 WebView）
- 登录改成原生 Compose 页（`ui/LoginPage.kt`）：短信验证码与扫码两条路，接口复用 `ApiBridge.dispatch`（`sendCode` / `loginAll` / `qrStart` / `qrPoll` / `qrToken`），登录态与车况、控车、钥匙共用一份，不再经过任何网页；登录成功后主界面各页按 `epoch` 重建取数
- 删除 WebView 承载：`MainActivity.java`（505 行）、Manifest 里的旧 activity 声明、通知点击跳转改到 `NativeMainActivity`；「我的」页按钮从「扫码登录（跳旧页）」改成「登录（开原生页）」
- 删除前端资源：`web/index.html`（324 KB）、`web/js/three/{three.min,GLTFLoader,OrbitControls,meshopt_decoder}.js`、`web/server.js`（本地调试服务）、`web/3D/thumbs/`；`tools/prepare-assets.ps1` 不再铺 H5 与 js，只铺 3D 车型库、原生库与应用凭证
- 仓库语言构成随之外科手术式收缩：HTML（23.9%）与 JavaScript（11.6%）归零，只剩 Kotlin（界面）、Java（业务桥与 BLE/云端）、C++/C（GL 内核与 libwebp）
- 清掉历史自动生成命名的工具类：统一到 `key/StrJoin.java`（与 `String.join` 等价），删除零引用的 `key/KeyDump.java`
- 删除 11 个零引用 drawable（`wg_btn_green/off/pink/purple`、`wg_circle_blue/green/orange/pink/purple`、`wg_btn_info`、`wg_gloss`）；车机功能码资料从 `web/reference/` 移到 `docs/reference/`
- 代码与注释同步去 WebView 表述：`ApiBridge`、`BleBridge`、`CarApi`、`CarData` 全部改为「调用方 → dispatch / 桥 → 引擎」的口径
- 产物：`dist/随行-UNI-V-v5.2.8.apk`（45,968,990 字节，arm64-v8a，SHA-256 `8e9ee6ce…bb22b71`），GitHub Release 资产 `Suixing-UNI-V-v5.2.8.apk`；云端 run 51731425938 全绿，`apksigner` 核对签名 `CN=CarCtrl`（指纹 `7195ceb2…`）与本机一致，可直接覆盖升级；`update/update.json` 已回填真实 size 与 sha256
- 真机已验证（192.168.1.13:39513）：覆盖安装后车况页（3D 车模、车牌、油量续航、车况速览）与「我的」正常；「重新登录」打开原生登录页；扫码页实测 `QrLogin: generate http=200 qid=… imgLen=1156`，二维码正常渲染并可刷新；「关闭」回到主界面无残留
- 已知边界：短信登录要真实下发验证码才能走到 `loginAll` 成功分支，本轮只验到发码前的界面与参数校验；扫码登录要另一台设备上的引力域扫码确认，未在自动化里走完

## v5.2.7（versionCode 153，自动打包发布 + 更新源加固）
- GitHub Actions 自动打包发布：`.github/workflows/android-release.yml`，打 tag（`v5.2.7` 形式）或在 Actions 页面手动 Run workflow，即在云端完成「装 SDK/NDK/CMake → 还原签名材料 → 资源准备 → 编译 Release → 创建 Release 并上传 APK → 回填 `update/update.json` 并提交」
- 证书不上传但参与云端签名：`KEYSTORE_BASE64 / STORE_PASSWORD / KEY_PASSWORD / APPKEYS_JSON` 四个仓库 Secrets 保存签名材料与应用凭证，构建时解码到 runner 的 `local/signing/`，签名后 `if: always()` 清理；workflow 只由 tag 与手动触发，不接受 fork PR 触发，日志里不 echo 任何口令
- 签名配置外置：`android/app/build.gradle.kts` 不再写死口令，改为读 `local/signing/keystore.properties`，其次读环境变量 `SX_STORE_PASSWORD / SX_KEY_PASSWORD / SX_KEY_ALIAS / SX_KEYSTORE`；本地构建行为不变，仍是同一张 `CN=CarCtrl` 证书（apksigner 已核对指纹一致）
- 资源准备抽成脚本：新增 `tools/prepare-assets.ps1`，把 `web/index.html`、`web/js/**`、`web/3D/*.glb`、`local/native/libs/**`、`local/native/assets/**` 铺到打包目录，应用凭证由 `SX_APPKEYS_JSON` 注入；本地与 CI 走同一条路径，避免「本地能出包、云端缺资源」
- 更新清单四源取最新：新增 `ghproxy.net` 转发的 `github.com/.../blob/main/update/update.json?raw=true` 作为首选源（走网页路由回源，发版后立刻可读），保留 jsDelivr、镜像 raw、直连 raw；四个源全部取回后取 `versionCode` 最大的一份，避免 jsDelivr 12 小时缓存导致新版本查不到
- 安装包下载带镜像重试：Release 资产直连超时时，自动改走 `ghproxy.net` 前缀重试同一地址（实测手机侧直连 `github.com` 会超时，镜像可正常拉完 44 MB）
- README 目录表把 `dist/` 的「交付 APK 归档」从叉号改为「本地」，并新增 `.github/workflows/` 一行；构建章节补三件事：资源准备、签名口令外置、云端发布
- 产物：`dist/随行-UNI-V-v5.2.7.apk`（46,238,952 字节，arm64-v8a），GitHub Release 资产 `Suixing-UNI-V-v5.2.7.apk`，SHA-256 `72658c48…d78edd11e8e7d`
- 云端流水线实测：`Android Release` run 全绿（装 SDK 组件 → 还原签名 → 资源准备 → 编译 → 建 Release → 回填清单 → 清理），Release 资产 46,238,952 字节，`apksigner` 核对签名证书仍是 `CN=CarCtrl`（指纹 `7195ceb2…` 与本机一致，可覆盖升级）
- 真机已验证（192.168.1.13:39513）：152 上「检查更新」读到 153 → 弹窗版本对比与更新说明 → 点「下载并安装」跳「安装未知应用」授权 → 允许后从镜像拉完 46 MB → `download ok size=46238952 sha256=72658c48…` 校验通过 → 系统安装器覆盖安装 → 应用内版本变 **5.2.7（153）**，登录态与车辆数据原样保留
- 已知边界：GitHub Actions 首次构建要下载 NDK/CMake（约 2 GB），冷缓存耗时偏长；`ghproxy.net` 属于第三方加速节点，若其失效则回退到 jsDelivr 与直连 raw，检查与下载都会自动降级而不是报错

## v5.2.6（versionCode 152，应用内更新 + 更新源上线）
- 应用内更新（检查 → 下载 → 校验 → 安装）：新增 `ui/SxUpdater.kt`，读取仓库 `update/update.json` 比对 `versionCode`，命中新版本后按 `apkUrl` 下载到 `cacheDir/updates/app.apk`，校验 `sizeBytes` 与 `sha256` 再经 `FileProvider` 交系统安装器；下载带进度条与失败提示，已缓存的包直接复用不重复下载
- 更新清单三源容错：jsDelivr（`cdn.jsdelivr.net/gh/...@main`）、`ghproxy.net` 镜像、`raw.githubusercontent.com` 直连，三源全部取回后取 `versionCode` 最大者（CDN 缓存滞后不会漏掉新版本），三源都失败才算检查失败；APK 下载直连失败时自动改走镜像前缀重试，Release 资产会 302 跳 CDN，下载器手动跟随最多 5 跳
- 入口两处：启动后静默检查一次（同一台机器六小时内不重复请求，命中新版本才弹窗，不打扰日常使用）；「我的 → 关于」新增「检查更新」，手动检查即时反馈「已是最新版本 / 发现新版本 / 检查失败原因」
- 权限与共享：清单新增 `REQUEST_INSTALL_PACKAGES`；新增 `androidx.core.content.FileProvider`（authority `${applicationId}.fileprovider`）与 `res/xml/sx_file_paths.xml`，只暴露 `cacheDir/updates` 且仅授临时读权限，不动其他目录
- 首次安装提示：未授予「安装未知应用」时先跳系统授权页并提示「允许后回来再点一次」，不在应用内伪造安装流程
- 更新日志格式：`update/update.json` 携带 `versionCode / versionName / apkUrl / sizeBytes / sha256 / notes / pageUrl`，发布时由脚本按实际产物回填，清单与 APK 一一对应
- 产物：`dist/随行-UNI-V-v5.2.6.apk`（arm64-v8a，43.97 MB），GitHub Release 资产同名 ASCII 名 `Suixing-UNI-V-v5.2.6.apk`
- 真机已验证（192.168.1.13:39513）：`sxupdate check ok vc=152`、手动检查返回「已是最新版本 5.2.6」；发现新版本 → 下载 → 校验 → 安装器这条完整链路的验证记录见 v5.2.7
- 已知边界：更新清单与 APK 都托管在公开仓库与 Release 上，私有仓库状态下清单不可匿名读取（需仓库公开）；校园网/企业网屏蔽 jsDelivr 与 raw 时检查会失败，此时「检查更新」会给出具体原因而不是静默无响应

## v5.2.5（versionCode 151，小组件六键定稿 + 3D 视角限位 + 文档开源化）
- 小组件回归安卓通用池：按小米私有声明试配后实测「支持小部件应用」列表里本应用整组消失（私有声明与原生池互斥，个人自用包又进不了小部件中心），4 个 receiver 的私有属性全部撤回，只保留标准 `appwidget-provider`，小米 / OPPO / vivo / 原生 Android 的添加面板都能正常看到并拖入
- 小组件内容垂直居中：大卡根布局 `wrap_content`→`match_parent` 并加 `center_vertical`，迷你卡居中、空调卡补 `center_vertical`；按钮内图标与文字原有贴顶问题，给 10 处按钮补 `paddingTop=7dp`，上下留白对称
- 大卡改 2×3 六键：解锁 / 锁车 / 启动 / 熄火 / 尾门 / 寻车，新增「熄火」指令位（`WidgetLogic.CMD_FIXED` 增补 `5=EngineOff`），`WidgetProvider` 改为 `views[]`＋`cmds[]` 双数组映射，六键同宽 56dp，不再出现「3+2」不等宽
- 小组件配色收口：按钮底从白底+1dp 描边改为浅主色 `#EFF4FE`（按下 `#DCE9FF`）、14dp 圆角无描边、文字主色 `#0A5AD6`，读数块 `#F1F4FA`、卡片 `#F1F4FA` 内嵌；熄火图标描边由灰改主色，六个按钮不再有一个突兀发灰
- 小组件真实预览图：大卡与横条从真机截图裁出卡片区域（1236×1174 / 1236×630）生成 `drawable-nodpi/wg_preview_big|bar.png`（50px 圆角透明遮罩），并在 `appwidget-provider` 里挂 `previewImage`——选择器里直接看到成品卡片，不再只有应用图标（MIUI 不渲染 `previewLayout`，`previewImage` 有效）
- 3D 车模去掉后牌穿模：`sx_gl.cpp` 只绘制车头车牌（尾门曲率与贴片位置对不上，后牌会插进钣金），同时把水平视角夹到 ±1.05 rad，正常手势看不到车尾剖面
- 后视镜随锁态折合：`sx_gltf` 按部件包围盒与质心把左右镜片归拢成独立镜件（`kRadius/kMaxDy/kMaxBox` 阈值），`SxGlView.setMirrorFold` 驱动 `g_mirrorTarget/g_mirrorAnim`，上锁收镜、解锁展开，带插值动画
- 远程相册多页聚合：`photos` 由单页 200 条改为最多 5 页聚合（每页 200，取到不足一页即停，上限 1000），标题补「已扫 N 条」，日志 `sxphoto photos=N pages=P inCar=M`——此前更早的车内任务被单页窗口挤出，看起来永远「车内 0」
- 文档全面重整（去 H5/WebView 时代口径）：`docs/BUILD.md` 重写为 Gradle 9.5 + Kotlin/Compose + NDK 口径（环境表、两条构建坑、版本号出处、验收清单）；`docs/设计规范.md` 重写为 `SxTokens` 令牌版并新增「桌面小组件视觉」一节；`docs/安装说明.md`、`docs/版本存档与回退.md`、`docs/CONTRIBUTING.md`、`docs/SECURITY.md` 与两篇蓝牙方案文档同步更新；`web/API.md` 重写为《云端接口与认证》——四类通道、公共头与 token 生命周期、账号/车辆/车况/控车/体检/维保/轨迹/相册各接口的路径与字段、RSA-OAEP 信封构造、18 条指令名表、OSTSP 签名公式与 mTLS 下载流程，可据此对接；凭证一律占位，签名密钥与 `local/` 不入库
- 仓库表述统一：代码注释、日志与文档中的过程性描述全部改为按规范/按接口实现的中性表述，README 与 CHANGELOG 保持「独立研发的个人用车客户端」口径
- 产物：`dist/随行-UNI-V-v5.2.5.apk`（arm64-v8a，43.96 MB）
- 真机已验证（192.168.1.13:39513）：四套小组件在安卓通用池可见、大卡与横条显示真实卡片预览、「我的」页版本 5.2.5（151）、相册 `photos=292 pages=2 inCar=0` 且按日期分组 2×2 方位格正常、车模前牌完整无穿模、上锁态后视镜收拢
- 已知边界：本机账号近 292 条媒体记录全为车外，车内 0 属于真实取数（需车辆通电、车内摄像头就绪后拍照才会新增）；miuiWidget 私有声明会让组件从小米小部件中心之外的原生池消失，个人自用包不启用；尾牌不贴是为了避免钣金穿插，车头牌足够识别

## v5.2.4（versionCode 150，沉浸状态栏 + 全新 LOGO + 小组件统一 + 相册定盘）
- 沉浸式：`NativeMainActivity` 改 `setDecorFitsSystemWindows(false)`，状态栏/手势条透明、图标明暗跟随主题（浅色深图标、深色浅图标）；顶栏自绘「随行 / 页名」左对齐大标题，底部导航从 Material 条换成自绘线性图标（车 / 方向盘 / 路线 / 螺母 / 人，1.7dp 圆头描边），选中态主色
- 全新 LOGO：品牌蓝对角渐变圆角底 + 白色侧视车形 + 三条速度线，`tools/make_icon.ps1` 一键生成 5 档密度 `ic_launcher.png` 与自适应图标前景 `ic_launcher_fg.png`（内容收在中心 74% 安全区），`ic_launcher.xml` 补 `monochrome` 单色层（Android 13 主题图标可用），图标底色改渐变 drawable
- 桌面小组件整体重做：4 套（大卡 4×4 / 一键启动 2×2 / 四键横条 4×2 / 空调 4×2）全部换成与 App 同一套冷白渐变底 22dp 圆角 + 1dp 浅描边、白色描边按钮、蓝色线性图标，去掉旧的彩色糖果钮与顶部彩虹光带；名称文案去掉编号改为「车况与车控 · 大卡 / 一键启动 · 迷你 / 四键快捷 · 横条 / 座舱空调 · 温度」
- 小组件按厂商适配：4 套 `appwidget-provider` 全部补 `targetCell` / `minResize` / `previewLayout`，`resizeMode` 统一为双向（原来迷你卡是 `none`，负一屏与折叠屏里加不了也缩不动）；清单给每个 receiver 加 `miui.appwidget.category`（大卡/迷你=信息、横条/空调=工具），小米负一屏按分类归组；ColorOS / OriginOS 侧走标准 AppWidget，添加面板可直接预览，尺寸可拖到负一屏栏位
- 车模拖动不再带动页面：`SxGlView.onTouchEvent` 不再消费触摸，改由车模卡在 Compose 的 `PointerEventPass.Initial` 阶段统一接管并 `consume()`，手指落在车模上只转车模、页面纹丝不动（此前 `detectDragGestures` 要等 touch slop，父级 `verticalScroll` 会先抢走事件）
- 车模车牌补齐：贴片纹理从 480×160（3:1）改为 620×197（与真牌 440×140mm 同比），贴片高度 `hh` 0.075→0.07 与纹理同比，字号先按高度定、再按实测字宽收紧到牌面 86% 以内，实测「浙K566A2」整串完整不再被裁
- 远程相册重排：改全屏卡片（宽 94%，高 560dp 内滚动），顶部「全部 / 车外 / 车内」三段；车外按一次拍照任务分组，组内固定 2×2 方位格（左上 前视 · 右上 左视 · 左下 右视 · 右下 后视），缺哪个方位用「未拍」占位，不再出现上排「左右前后」下排换序；单元格从 3 列 1:1 放大到 2 列 4:3
- 车内照片取数扩容：`photos` 一次取 200 条（原来 40 条只覆盖最近 10 次车外拍照，更早的车内任务会被挤出列表，看起来永远「车内 0」）；同时输出 `sxphoto photos=N names=…` 日志便于核对
- 拍照指令加超时放行：`CarApi.controlSoft`（25s）用于车外/车内拍照，云端签名多次往返偶尔超 1 分钟，到点提示「云端响应较慢，指令可能已下发，稍后进相册确认」，按钮不会一直挂在「下发中」
- 四键横条补状态回写：尾门开着时按钮文字直接显示「关尾门」，通道胶囊文案统一为「云端 ⇄ / 蓝牙 ⇄」并换新色板
- 产物：`dist/随行-UNI-V-v5.2.4.apk`（arm64-v8a，43.76 MB）
- 真机已验证（192.168.1.13:39513）：状态栏沉浸且图标深色可读、底部线性图标选中蓝色、车模区上下拖只改视角且页面不滚、车牌「浙K566A2」完整、相册两列 4:3 固定方位分组、车内拍照按钮 28s 内自动放行、「我的」页版本 5.2.4（150）
- 已知边界：车内照片与车外共用 `getMediaFilesByUserIdAndCarId` 一个接口（车外靠文件名 `_F/_D/_R/_P_` 区分，无标记即车内），本机账号近 200 条记录全是车外，故车内显示 0 属于真实取数结果，需车辆通电且车内摄像头就绪后拍照才会新增

## v5.2.3（versionCode 149，车模车牌 + 玻璃可见 + 相册与轨迹汇总）
- 车模贴车牌：新增 `nativeSetPlatePixels`（Kotlin 画「蓝底白字」位图 → 传 ARGB 像素 → 渲染线程上传纹理），前后保险杠各贴一块，实测前牌 `浙K566A2` 落在前进气格栅下方、后牌落在尾门下部；车况页不再叠右下角蓝牌角标
- 车窗玻璃真正可见：`sx_gltf.cpp` 原来把所有 `alphaMode=BLEND` 材质整段跳过，导致侧窗玻璃压根不渲染（升降看不出差别）；改为只放行材质名含 `WindowGlass` 的，并给深色 tint `(0.20,0.24,0.30)` —— 实测关窗是深色玻璃、开窗后内饰露出来，升降能一眼分辨
- 车模旋转方向改成跟手：`g_yaw -= dx * 0.012`（原来手指右滑车往左转），俯仰仍限 -3°~31°，车模依旧不自动旋转
- 座舱气候重做审美：左侧 21sp 大状态（模式 · 温度）+ 右侧圆形电源键（开=主色实底，关=浅底），参数区收进内嵌块（模式四段等宽块、选中主色实底；温度/风量换方形圆角 ± 按钮），与车况速览/胎压卡同一套圆角语言
- 轨迹加汇总：按当前筛选口径累加，出「总里程 / 行程次数 / 总油耗 / 平均油耗（Σoil ÷ Σkm × 100）」，实测今天 2.5 km · 1 次 · 0.2 L · 8.5 L/100km（与车况页平均油耗一致）；行程列表不再只显示 12 条，全部列出并带上每段耗油
- 远程相册重做：顶部「车外 N / 车内 N」分段，按拍摄日期分组（组头 `MM/DD` + 张数），组内 3 列网格 + 方向角标（前/左/后/右视），点开看大图；入口从 chip 换成整行卡片按钮
- 修相册图片一直不显示（根因）：`produceState` 里直接开 `HttpURLConnection`，跑在主线程抛 `NetworkOnMainThreadException`，异常被 `runCatching` 吞掉只剩占位「…」；改到 `Dispatchers.IO` 并输出 `sxphoto` 日志，缩略图 URL 按「原样 https → 压质量/缩放 → 原始串」逐个回退，实测 40 张车外照全部加载
- 放行媒体 CDN 明文：新增 `res/xml/sx_network.xml`（`cleartextTrafficPermitted=true`），清单 `usesCleartextTraffic` 同步为 true；账号与控车令牌仍走 https 网关
- 充电状态：`CarSnapshot` 补 `chargeOn / chargeGunIn / chargeLeftMin`（字段：`chargeStatus/chargerStatus/batteryChargeStatus`、`chargingGunConnectionState/acChargeGunConnectionState/…`、`chargDeltMins/chargeTime/remainingChargeTime`），混动区在车端有字段时出「充电中 · xx% · 约 xx 分钟充满 / 已插枪 · 未充电 / 未在充电」，燃油车没有这些键就不占位
- 下线混动调试开关：「我的 → 车型映射」里的「混动布局预览（调试）」整段删除，`SxPrefs.hybridPreview/setHybridPreview` 一并移除，能量卡只看云端车型
- 产物：`dist/随行-UNI-V-v5.2.3.apk`（arm64-v8a，45.93 MB）
- 真机已验证（192.168.1.13:39513）：前/后车牌贴片、开窗后玻璃降下露出内饰 → 关窗复原、右滑车模跟手、轨迹汇总 2.5 km/0.2 L/8.5 L/100km、相册 40 张车外照按 12/18 与 12/17 分组显示、「我的」页调试开关已消失且版本显示 5.2.3（149）

## v5.2.2（versionCode 148，空调全协议 + 电耗 + 3D 联动收口）
- 座舱气候改成完整空调面板：总开关（Switch）+ 模式四段（自动 / 制冷 / 制热 / 通风）+ 温度 18~32℃ ± + 风量 1~8 档 ±；参数按 `OpenAir` 指令规范：`{temperature, airTempSupplement:"0", airModel, windPower}`，关空调只发 `{airStatus:0}`；运行中改模式/温度/风量会立即重下发一次，空调关着时只存本机（`sx_native_ui` 的 `ac_temp/ac_mode/ac_wind`）
- 控车码入口：控车页新增「控车码」卡，写入本机并同步 `setPin`；`exec` 请求体统一带 `pin`（原来只有 `{cmd}`），与 web 版一致，云端要求校验时不再因缺 pin 失败
- 远程拍照：控车页新增「车外拍照 `photograph` / 车内拍照 `InCarPhoto`」+「查看远程照片」相册（`photos` 接口，缩略图按 web 口径压 `quality=0.6&scale=0.4`、大图 `http:`→`https:`，文件名 `_F/_D/_R/_P_` 判前/左/后/右视，无标记算车内）
- 满油续航：新增 `预计满油续航 = 当前续航 ÷ 油量百分比`，油量百分比按油箱容量换算；油箱容量在「我的 → 能量参数」可改（默认 50 L，限 20~150），剩余油量旁同时显示百分比
- 混动电耗：混动车型（或调试预览）能量卡改 2×2，补「平均电耗 kWh/100」，取值顺序（`powerConsumption100km/avgPowerConsumption/hundredPowerConsume/…`）
- 车型禁止手选：车型映射卡改只读，车型由 `carStatus` 的 VIN / 车型码自动识别一次并记住；「我的」加「混动布局预览（调试）」开关，燃油车上也能看混动续航排版
- 3D 与车况联动：`nativeSetOpen(mask)` 接线到 Kotlin（0~3 门 / 4 尾门 / 5~8 窗），车况页按 `doorsOpen/windowsOpen/trunkOpen` 实时下发；真机实测下发 `OpenWindow` 后 3D 四窗降下、`CloseWindow` 后复原
- 修 3D 两个体验问题：① 拖动车模会顺手把 `g_openMask` 清零（门窗状态被抹掉）—— 现在拖动只改视角；② 车模不再自动 360° 旋转，俯仰限制在 -3°~31°，避免被拖成俯视看不出车身
- 轮胎去白圈：`C281_Tex_Wheel` 的 `baseColorTexture` 指向的是 image 11（紫蓝法线图），当底色贴上就是白圈；改为丢贴图 + 深黑底色 `(0.055,0.058,0.062)`
- 轨迹筛选真正生效：接口一次返回全部历史（147 条，带 `startTime`），今天 / 昨天 / 近 7 天 / 全部改本地按日期过滤，实测 1 / 1 / 25 / 147 条
- 产物：`dist/随行-UNI-V-v5.2.2.apk`（arm64-v8a）
- 真机已验证（192.168.1.13:39513）：空调面板与开关、混动布局排版、轨迹四档筛选、车窗开→3D 降窗→关→复原、车模静止不转
- 空调链路实测：开空调下发 `{"temperature":24,"airTempSupplement":"0","airModel":0,"windPower":3}`、切制冷重下发 `airModel=1`、关空调下发 `{"airStatus":0}`，面板状态随之在「运行中 / 已关闭」间切换，模式与档位被记住

## v5.2.1（versionCode 147，车漆可选 + 车牌自动 + 通道切换挪到右上角）
- 车漆真正可选：7 种漆色（珍珠白 / 星耀银 / 深空灰 / 曜夜黑 / 炽焰红 / 星际蓝 / 安第斯灰）落在车模卡下方的色板条，选择存 `sx_native_ui` 并被记住；`sx_gl.cpp` 按 GLB 材质名判定车漆件（`*_CarPaint`、`*_GreyCarPaint`、`*_N_Body_Ext` 命中，`BlackCarPaint` 排除），实测 13 个漆件、点红色整车变红而黑顶/窗框/格栅保持原色
- 漆面着色：`uPaint` uniform 走「纹理 × 漆色」再混 62% 纯漆色，另加一道宽高光（指数 5），黑漆也能看出曲面，不再死黑一块
- 修色板点不动：3D 是 SurfaceView，铺满整张卡片时会吃掉卡片内浮层的点击事件；把色板移出车模卡、并把 `AndroidView` 的 `key()` 从 `(车型, 车漆)` 收窄到「只跟车型」，换漆只改 uniform，不再重建 SurfaceView（原来换色会视角归零 + 闪黑）
- 车牌改为云端自动下发：`carStatus` 里没有车牌字段（实测键表只有 vin/seriesCode/confId 等），真实来源是官方车辆列表 `/app2/api/user/cars` 的 `plateNumber`，按 `carId` 对齐取当前车、取不到退第一辆；车况页右下角蓝牌显示实测 `浙K566A2`，「我的 → 外观」里车牌只读显示「浙K566A2 · 自动」，不再有手填弹窗
- 控车通道切换挪到顶部栏右侧：控车页右上角「云端 ⇄ 蓝牙」胶囊，点一下切通道并写入 `bleStatus.ctrlMode`；原先底部那对通道按钮已删除，卡片内保留一行当前通道说明
- 车模卡改云母磨砂底（`nativeSetBackground`：径向渐变 + 顶部雾光 + 细颗粒 + 车底椭圆柔影），卡片圆角 24dp 带投影，车型胶囊浮在左上
- 产物：`dist/随行-UNI-V-v5.2.1.apk`（arm64-v8a）
- 真机已验证（192.168.1.13:39513）：色板点击即变色、车牌自动显示、切页与换漆均无崩溃

## v5.2.0（versionCode 146，五页全原生：车况 / 控车 / 轨迹 / 维保 / 我的）
- 五页全部改成 Kotlin + Compose 原生实现，占位页清零：车况页（真车模 + 能量续航 + 车况速览 + 胎压 + 座舱气候）、控车页（14 条指令 + 钥匙开通 + 无感开关 + 通道切换）、轨迹页（按日期拉官方行程）、维保页（官方体检 + 智能维保）、我的页（登录态 / 车型映射 / 版本 / 退出）
- 新增 `ui/CarApi.kt`：Compose 页统一走 `ApiBridge.dispatch`，与 WebView 版同一套接口，不另开网络通道；内含 11 款车型表（C211/C281/C281_P/C589/CD569/S202/S203/S311/S311_P/S311MCA/V301 欧尚 A800 无可视模型），选择存 `sx_native_ui` 并被车况页记住
- 新增 `ui/SxTheme.kt`：设计令牌（卡片 22 / 内层 15 / 主视觉 24 / 小件 12 / 微件 8）与 `SxCard/SxSectionTitle/SxMetric/SxVital/SxChip` 组件，浅色/深色跟随系统
- 新增 `ui/Pages.kt`：五页实现；重写 `ui/CarData.kt` 补胎压（四轮 kPa + 180~290 判定）、空调、内外温、车牌、soc/纯电续航/综合续航、平均油耗
- 维保页按官方真实结构重做：`carcheck` 的 `result.score/status/normalCount/riskCount/faultCount/details[].child[]` 与 `maintInfo` 的 `mileLeft/dayLeft/maintainMile/lastMile/totalMile/advices/records`；实测 100 分 · 10 项正常 · 保养还剩 7232 km / 104 天 · 零部件建议 7 项
- 轨迹页实测拉到 147 条行程，地址与里程与官方一致；控车页 `exec` 实测下发 `FlashLight` 成功
- 修 3D 视图切页必崩（SIGSEGV，`sx-gl-render` 在 `libGLESv2_adreno` 内 memcpy 崩，fault addr 0x0）：① `nativeSetWindow` 先 `eglMakeCurrent(无 surface)` + `eglDestroySurface` 再换窗口；② render/setWindow/resize/release 共用一把 `std::mutex`，`nativeRender` 开头校验窗口；③ `ensureEgl` 改成 display/context 只建一次、surface 按需重建（原来 `g_display != NO_DISPLAY` 直接 return true，surface 已销毁还照画）；Kotlin 侧 `surfaceDestroyed` 先停线程 join(2000) 再交还 surface，`onDetachedFromWindow` 停线程后 `nativeRelease`，释放时清空 `g_program` 等 GL 名字
- 产物：`dist/随行-UNI-V-v5.2.0.apk`（43.7 MB，arm64-v8a）；真机切页 4 次无崩溃，crash buffer 为空

## v5.1.0（versionCode 145，原生版可用第一步：真车模 + 真实车况 + 原生启动入口）
- 真车模上线：`cpp/sx_gltf.{h,cpp}` 用 cgltf + meshoptimizer + stb_image 解析 `assets/3D/C281.glb`（UNI-V），替换原占位方块；实测 82 个 primitive、半径 2.65、首帧 glError=0
- 修 GLB 三个硬问题：① `EXT_meshopt_compression` 的 `meshopt_compression` 是内嵌结构体不是指针，编译期就报错；② 车模位置是 `KHR_mesh_quantization` 的 normalized SHORT，按 float 直接读会得到 inf 半径、模型缩成 0 不可见（半径 inf 是这次的定位关键）；③ 每个 mesh 节点自带 scale/translation，不乘世界矩阵所有零件会叠在原点（画面出两个锥形怪体就是它的表现）
- 材质分色：读取 `pbrMetallicRoughness.baseColorFactor` 作为每个 primitive 的 tint，车漆/黑轮毂/深色玻璃能分开；车模自带的透明阴影板（node `Shadow` + alphaMode=BLEND）不再渲染，车底不再出现白板
- WebP 贴图：模型 13 张贴图全是 `image/webp`，stb_image 不支持，接入 libwebp 1.4.0 解码（只保留 dec/dsp/utils/enc/sharpyuv 源文件，`-fno-emulated-tls` 关掉模拟 TLS —— 本机 bionic 不导出 `__emutls_get_address`，否则 dlopen 直接失败）
- 真实车况：新增 `ui/CarData.kt`，走既有 `ApiBridge.dispatch("oaStatus")`，字段取值顺序（fuelLeftover/fuelLiter、remainedOilMile/range、totalOdometer/mileage…），锁态与发动机状态复用 `CarState`；车况页 60 秒自动刷新，实测显示 15.0 L / 226 km / 39489 km / 已锁 / 已熄火 / 门窗全关
- 启动入口切到原生：`AndroidManifest.xml` 的 MAIN/LAUNCHER 从 `MainActivity`（WebView）移到 `ui.NativeMainActivity`，旧页保留为普通入口便于对照回退
- 相机与视角：俯角 0.14、观察距离 4.6、32° 透视，车模按包围球归一化到半径 1.6，横向拖拽可旋转
- 产物：`dist/随行-UNI-V-v5.1.0.apk`（43.6MB，versionCode 145）
- 真机已验证（192.168.1.13:39513）：桌面点图标直达原生页，车模与云端车况同屏正确，无崩溃
- 状态说明：车况页已真实可用；控车/轨迹/维保/我的四页仍是占位，按 tab 逐个迁移，控车链路继续复用 `BleBridge` / `OpenApi`

## v5.0.0（versionCode 144，原生迁移第 1 步：Compose 壳 + C++ GL 内核 · 预览分支）
- 构建体系换轨：迁移分支改用 Gradle（AGP 9.3.0 内置 Kotlin）+ Compose BOM 2026.02.01，compileSdk 37 / buildTools 37.0.0 / NDK r27d；旧的 aapt2→javac→d8 脚本与 Groovy 构建文件改名 `*.legacy` 保留为应急通道
- 原生界面壳：`ui/NativeMainActivity.kt` 落地 5 个 tab（车况/控车/轨迹/维保/我的）+ 设计令牌（卡片 22dp / 内层 15dp / 主视觉 24dp / 小件 12dp / 微件 8dp），深色跟随系统
- 3D 内核（C++/NDK）：`cpp/sx_gl.cpp` 自建 EGL 上下文 + GLES2 着色器与网格绘制；`gl/SxGlView.kt` 用 SurfaceView + 独立渲染线程承载，已嵌入车况页主视觉，支持横向拖拽
- 只打包 arm64-v8a（CyWall 原生库仅有 arm64），APK 43.3MB；签名沿用 `local/signing/carctrl.jks`
- 产物：`dist/随行_原生预览_v5.0.0.apk`
- 真机已验证（192.168.1.13:39513 安装启动）：EGL 就绪 1328x700、首帧 aPos=0/aColor=1、glError=0，车况页成功渲染出 GL 画面；期间修掉两个真 bug：跨线程 `eglMakeCurrent` 抢上下文、顶点 z 超出 [-1,1] 被裁剪面整片剪掉（旧版只剩清屏色）
- 状态说明：预览分支，launcher 仍是旧 WebView 版；下一步接 cgltf + meshoptimizer 解析 `web/3D/*.glb`，替换占位盒车（已在 v5.1.0 完成）

## v4.9.83（versionCode 143，按 SDD 规范收敛设计令牌 + 车况速览并为单卡）
- 新增项目级规范 `/.sdd.yaml`：架构分层与迁移目标（界面转 Gradle + Compose，3D 走原生 GL）、依赖锁步（AGP 9.3.0 + Kotlin 2.2.10 + Compose BOM 2026.02.01）、发布四件套、安全红线、Review 清单
- 新增 `docs/设计规范.md`：令牌表（`--r` / `--rs` / `--r-xl` / `--r-sm` / `--r-xs`）、版式阶梯、卡片规则、深浅色口径、提交前自检清单
- 新增 `tools/sdd-check.ps1` 自检脚本：校验圆角/描边/内联样式/CHANGELOG 与 APK/tag 产物/Java 行长/密钥入库；存量债务走 `tools/sdd-baseline.json` 棘轮（只减不增），当前全绿
- 车况速览改单卡结构：原来 4 个独立小卡 + 一条独立「门锁/灯光」条，改为一张 `.vital-cards` 卡，2×2 之间用 `.5px` 内部分隔线，底部两项同卡分隔，与「能量与续航」卡完全同源
- 全站样式收敛：圆角 px 字面量 65 处归入令牌（新增 `--r-sm` 12px / `--r-xs` 8px），`border:1px solid` 18 处改 `.5px solid`，原先 10/11/13/14/16/17/18/19/20/22/24/26px 共十余种圆角统一为四档
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.83.apk`（`android/Suixing_v4.9.83.apk`）

## v4.9.82（versionCode 142，钥匙通道常态登录 + 钥匙入口合并成一行）
- 钥匙通道支持常态登录：`wyl_token` 有效期内直接复用，快过期先用 `wyl_refresh` 走 OAuth 静默续期，只有真过期才需要重新收短信；「我的」页那一行会显示"已登录 · 剩 N 分钟"
- 两个钥匙入口同一套闸门：token 过期时直接提示"钥匙通道登录已过期，请重新收短信登录"，不再出现点到一半才失败
- 控车页钥匙区精简：删掉「车内启动 · V2 车钥匙」整段（状态/开关/下载/清除四个控件）与它的轮询，合并成一行「蓝牙车钥匙 · 去开通 / 已开通 · 更新」，点击走与「腕有引力 · 钥匙开通」完全相同的申请链路
- 保留控车页独有的蓝牙开关：近车自动解锁、离车自动上锁、电池白名单
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.82.apk`（`android/Suixing_v4.9.82.apk`）

## v4.9.81（versionCode 141，两个钥匙入口统一，控件页文案改口）
- 控件页「下载 / 更新车钥匙」与「腕有引力 · 钥匙开通」现在走同一套完整链路（对账 → 申请 reqVkey 完整权限位 → 轮询下载 → 写入本地钥匙库）
- 修 token 来源：控件页原先拿的是车况通道 `token`，改用钥匙通道 `wyl_token`（回退 `qr_token`、`token`），避免两个入口一个能签发一个被拒
- 控件页文案去掉"需先在车厂 App 激活"的旧说法，改为"点下载自动向云端申请签发（车主全权限含启动），签发中可能等 1~2 分钟"
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.81.apk`（`android/Suixing_v4.9.81.apk`）

## v4.9.80（versionCode 140，钥匙开通改走完整申请链路，不再只"认领"）
- 根因：`cyProvision` 原先只调认领流程（registerSdk → reqVkUpdate → 下载已有条目），从不发 `reqVkey` 申请，云端本来就没有现成钥匙，所以永远 `downloadIds=0`、永远失败
- 改为走完整链路：对账 → 无可认领则 `reqVkey` 申请（完整权限位 含启动、主钥匙 车主全权限）→ 轮询 `reqVkDownload`（签发中 0x67/0x2b67 继续等）→ 组装 CHANVK1 写入本地钥匙库
- 失败文案改为服务端真实原因（申请被拒/仍在排队/材料不完整/下载失败码），不再只报阶段名
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.80.apk`（`android/Suixing_v4.9.80.apk`）

## v4.9.79（versionCode 139，修短信冷却误报成功 + 钥匙对账响应被截断）
- 短信冷却：服务端在冷却期也回 `code:0 操作成功`（实测）但并不真发短信，改为本机守住 60 秒冷却，冷却内再次点发送直接提示剩余秒数，不再显示"下发成功"
- 冷却状态写入本机，退出重进、切到"腕有引力 · 钥匙开通"入口同样生效，杜绝同一条短信被两个通道各要一次
- 钥匙开通入口不再绕过冷却另发一条短信；提示语明确"一个验证码只能登一个通道"
- 修 `CyWallCloud` 的响应解析：原先见到第一个 `}` 就截断，`reqVkUpdate` 这类含嵌套对象（restoreVkey）的响应必被截断成非法 JSON → 返回 null → 被判"下发失败"；改为按括号配对截取 + 等 chunked 终止块
- `cyProvision` 失败原因不再只报阶段名，`downloadIds=0` 时直接说明"云端没有可下载的钥匙，需先在车厂 App 签发"
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.79.apk`（`android/Suixing_v4.9.79.apk`）

## v4.9.78（versionCode 138，界面排版细化：分组呼吸感、数值层级、底栏观感）
- 分段标题字重与行距重排，标题行上间距 22px、下内边距 11px，段落之间不再挤成一团
- 卡片内边距统一 18px，说明文字行距 1.62，空状态留白 26px
- 设置列表行高 52px，右侧分隔线内缩 16px 与文字左缘对齐，右侧数值 13px、操作类数值加粗
- 车况四宫格间距 12px、标签 11px、数值 14px/650；仪表大字 74px；能量卡环 74px、数值 20px/750、分隔线降为 0.5px
- 底栏高度 60px 并改为近不透明玻璃，图标 22px、字号 10px/550，内容区 `min-height:0` 杜绝滚动时压到底栏
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.78.apk`（`android/Suixing_v4.9.78.apk`）

## v4.9.77（versionCode 137，扫码一次走通车况与控车，控车不再需要控车码）
- 车况读取改为 `statusSmart`：有扫码授权时优先走网关接口并归一到统一结构，字段不认识或失败才回退账号通道，页面不再被刷空
- 控车改为 `controlSmart`：有扫码授权走网关控车，不再需要控车码与短信令牌；已拿到任务号即视为下发成功，绝不二次下发；仅未下发时才回退旧通道
- 指令名兼容驼峰写法（`LockDoor`/`UnLockDoor`/`OpenEngine`/`CloseEngine`），老调用方无需改造
- 效果：日常用车只需扫一次码即可看车况、控车、开钥匙；短信验证码仅剩钥匙签发一次，控车码退化为兜底
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.77.apk`（`android/Suixing_v4.9.77.apk`）

## v4.9.76（versionCode 136，登录与判定一致性修复）
- 新增 `loginAll(phone, code, prefer)`：一次验证码同时登录车况通道与钥匙通道，优先通道先消费验证码，另一条尽力而为，不再让用户收两次码
- 控车结果判定收敛白名单：明确成功才算成功，明确失败才算失败，其余持续轮询至超时；`failed` 不再被误判为成功
- 超时口径对齐：单请求 15s、整体轮询 45s，超时明确提示“车辆可能未响应”
- 新增鉴权失效处理：401/403 或业务鉴权失败即清理授权态并提示重新扫码
- 锁状态判定收敛到 `CarState.locked()` 单点实现，云控与近车服务共用
- 自动解锁新增“车内手动锁车静默”：链路期间观察到锁态 0→1 即静默 30 分钟，重新解锁或判定离开后解除
- 扫码凭据支持自有应用覆盖（`assets/keys/appkeys.json` 的 `oaClientId`/`oaClientSecret`，缺省回退内置值）
- 死代码与临时联调代码清理
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.76.apk` / `android/Suixing_v4.9.76.apk`

## v4.9.75（versionCode 135，开放平台网关接入 · 未装机）
- 新增 `cloud/OpenApi.java`：请求签名（`X-VCS-User-Access-Token`/`X-VCS-Timestamp`/`X-VCS-Nonce`）、车况读取、控车下发与结果轮询
- 桥接新增 `oaStatus`/`oaControl`/`oaTokenInfo`，`oa*` 不校验账号令牌
- 修编译期异常声明（`JSONObject.put` 的 `JSONException`）
- 本版仅编译通过，功能由 v4.9.76 继续验证
- 产物：`android/Suixing_v4.9.75.apk`

## v4.9.74（versionCode 134，前端方法名对齐）
- 前端 `wanyouLogin` 改为 `wylLogin`，修“钥匙开通”按钮报“车控登录失败”
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.74.apk`

## v4.9.73（versionCode 133，车控登录通道与命名统一）
- 钥匙签发所需令牌改由车控登录接口获取并存独立键位，`cyProvision` 优先使用
- 新增桥方法 `wylLogin`/`wylInfo`；「我的 → 账号与安全」入口统一为「腕有引力 · 钥匙开通」，一次短信即可跑完签发流程
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.73.apk`

## v4.9.72（versionCode 132，接口串表核对）
- 新增 `dkDump` 桥方法，导出安全组件内置串表，确认网关前缀、签名头字段与登录路径
- 产物：`android/Suixing_v4.9.72.apk`

## v4.9.71（versionCode 131，扫码授权入口）
- 「我的 → 账号与安全」新增扫码授权入口，扫码后直接跑云端签发并导入钥匙，成功显示 `krIndex/sn`
- 修弹层作用域导致的启动卡登录页问题
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.71.apk`

## v4.9.70（versionCode 130，云端钥匙签发链路编入）
- 新增 `cloud/CyWallCloud.java`：身份初始化、mTLS 请求、注册 → 查询可下载钥匙 → 下载 → 分段导入全链路
- 编入 CyWall 客户端桥接类型
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.70.apk`

## v4.9.69（versionCode 129，扫码弹层独立）
- 扫码弹层提为全局组件，支持自动跑签发；修样式覆盖导致进登录页自动弹码
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.69.apk`

## v4.9.68（versionCode 128，授权态与账号态隔离）
- 扫码令牌与账号令牌分键存储，互不覆盖；修“未获取到车辆 carId”
- 前端区分两种登录结果：仅有扫码授权时进入受限主页并提示
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.68.apk`

## v4.9.67（versionCode 127，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.67.apk` 已归档，属 v4.9.61~v4.9.67 云端钥匙签发与扫码授权迭代区间。

## v4.9.66（versionCode 126，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.66.apk` 已归档，属 v4.9.61~v4.9.67 云端钥匙签发与扫码授权迭代区间。

## v4.9.65（versionCode 125，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.65.apk` 已归档，属 v4.9.61~v4.9.67 云端钥匙签发与扫码授权迭代区间。

## v4.9.64（versionCode 124，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.64.apk` 已归档，属 v4.9.61~v4.9.67 云端钥匙签发与扫码授权迭代区间。

## v4.9.63（versionCode 123，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.63.apk` 已归档，属 v4.9.61~v4.9.67 云端钥匙签发与扫码授权迭代区间。

## v4.9.62（versionCode 122，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.62.apk` 已归档，属 v4.9.61~v4.9.67 云端钥匙签发与扫码授权迭代区间。

## v4.9.61（versionCode 121，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.61.apk` 已归档，属 v4.9.61~v4.9.67 云端钥匙签发与扫码授权迭代区间。

## v4.9.60（versionCode 120，剥离诊断入口 · 日常版）
- 摘除全部临时诊断入口与探测代码，回归日常可用版本；版本记录与结论归档补齐
- 产物：`dist/随行_蓝牙数字钥匙_v4.9.60.apk`

## v4.9.56（versionCode 116，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.56.apk` 已归档，属 v4.9.50~v4.9.56 日常稳定性与超时阻断迭代区间。

## v4.9.55（versionCode 115，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.55.apk` 已归档，属 v4.9.50~v4.9.56 日常稳定性与超时阻断迭代区间。

## v4.9.54（versionCode 114，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.54.apk` 已归档，属 v4.9.50~v4.9.56 日常稳定性与超时阻断迭代区间。

## v4.9.53（versionCode 113，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.53.apk` 已归档，属 v4.9.50~v4.9.56 日常稳定性与超时阻断迭代区间。

## v4.9.52（versionCode 112，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.52.apk` 已归档，属 v4.9.50~v4.9.56 日常稳定性与超时阻断迭代区间。

## v4.9.51（versionCode 111，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.51.apk` 已归档，属 v4.9.50~v4.9.56 日常稳定性与超时阻断迭代区间。

## v4.9.50（versionCode 110，超时阻断）
- 建链 36s、指令 25s 硬超时，异常立即结束等待并回报，界面不再无限等待
- 产物：`android/Suixing_v4.9.50.apk`

## v4.9.49（versionCode 109，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.49.apk` 已归档，属 v4.9.48~v4.9.50 超时阻断与解闭锁去重迭代区间。

## v4.9.48（versionCode 108，自动解闭锁去重）
- 下发前读取车端锁状态：已锁不再发上锁、已解锁且距离近不再发解锁；冷却期与状态缓存协同
- 产物：`android/Suixing_v4.9.48.apk`

## v4.9.47（versionCode 107，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.47.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.46（versionCode 106，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.46.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.45（versionCode 105，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.45.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.44（versionCode 104，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.44.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.43（versionCode 103，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.43.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.42（versionCode 102，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.42.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.41（versionCode 101，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.41.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.40（versionCode 100，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.40.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.39（versionCode 99，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.39.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.38（versionCode 98，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.38.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.37（versionCode 97，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.37.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.36（versionCode 96，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.36.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.35（versionCode 95，归档占位）
- 无独立变更日志留存；`dist/随行_蓝牙数字钥匙_v4.9.35.apk` 已归档，属 v4.9.34~v4.9.47 蓝牙钥匙稳定性与 MCU 激活帧迭代区间。

## v4.9.34（versionCode 94，V2 算法动态恢复与协议落地）
- 调试桥接库 17.x 起 Java 桥改为可选加载（`Java is not defined`），回退到 16.7.19（Python 与 Android x86_64 server 同版本）恢复桥接
- 恢复 V2 算法：AES-128-CBC/NoPadding（16B key/IV）、ISO7816-4 填充（0x80+0x00）、CRC16/CCITT-FALSE 大端 2B、5 字节帧头 `5A|BE16(bodySize+2)|(dir|enc|resp|subpkg)|fsn`、TLV `tag+len1+value`、状态 TLV `0001<status>`、`createHexNonce(16)`→16 hex 字符→8 字节；云端 `addSign`=SHA256(按 TreeMap 键序拼接值)+`NONEwithRSA` 签名，`encode`=Gson 风格 HTML 转义 JSON 按 245B 分块 RSA/None/PKCS1Padding 加密后 base64；修正指令码 `0x01050100` / `0x01050200`
- 落地 `ble/v2/V2Crypto.java`、`V2Protocol.java`（纯 JDK、无凭据）；向量对拍脚本与 `V2ProtocolSelfTest.java` 全向量 PASS；构建通过，产物 `android/Suixing_v4.9.34.apk`
- 剩余门禁：云端授权/钥匙 `ENGINE(8)`/`LAUNCH` 权限与真车回归

## v4.9.33（versionCode 93，补官方 MCU 激活帧 + 心跳）
- 原生库 JNI 导出核对：`mcuActivate16()` = `05 0E | 时间戳(8,BE) | "abci" | 00 00`，`heartbeat16(a,b,c)` = `01 0E | 时间戳(8,BE) | 01 01 | a b c | 00`，两者都用 `frameHeartbeat` 的 0x启动通道 外层包
- `FrameCodec.mcuActivate16()` / `heartbeat16()`：纯 Java 构造，与 native 字节一致（不再依赖 so）
- `BleEngine.sendMcuActivate()`：9000 认证成功后立即补发 0x0E/0x05 激活帧，应答码进日志
- `BleEngine.heartbeatIfDue()`：长效连接期间每 12 秒发 0x0E/0x01 心跳；`NearUnlockService` linked 分支调用

## v4.9.32（versionCode 92，先连车再下载钥匙）
- `BleEngine.preconnectNoKey()`：不依赖钥匙，先 GATT 建链 + SELECT AID 验证车机，链路保持打开
- `BleEngine.authOnExistingLink()`：钥匙下载完立刻在同一链路上跑 AUTH（含 6A88 写证书）
- `BleBridge.ensureKey()`：改为「预连接 → 云端下载/认领 → 同链路双向认证」，返回 `preLinked` / `linkAuth` 便于判断车端是否当场认下 keyId
- 预连接失败自动回退为原来的纯云端下载流程，不阻塞

## v4.9.31（versionCode 91，能量卡布局 + 蓝牙钥匙自愈 + 未解锁门禁；v4.9.27~v4.9.31 区间累计改动）
- **能量卡重排**：圆环百分比改为「总续航占比」（纯电+燃油 相对 满电+满油；无电驱数据时回退油量百分比）；燃油续航/满油续航两列紧跟油量条；下方新增「油电混合总续航」三段（纯电续航 / 综合续航 / 电池电量）；总里程、平均油耗、平均电耗移到卡片最底部
- **车型判断保留**：仅混动/纯电车型（或车端确实上报电量、纯电续航）才显示电驱三段与平均电耗；纯油车只有 燃油续航/满油续航 + 总里程/平均油耗，不出现电量
- **蓝牙钥匙自愈**：连续 3 次被车机拒绝认证（6A88 无证书 / 6A80 / 6985 等）时自动重新从云端下发钥匙（每小时最多一次），并把重试放慢到 60 秒，避免车机反复提示「蓝牙钥匙异常」；成功建链后计数清零
- **未解锁不建链**：开机后设备未解锁（钥匙材料加密不可用）时暂停连接，避免向车机发送无效认证

## v4.9.30（versionCode 90，归档占位）
- 无独立变更日志留存；属 v4.9.27~v4.9.31 能量卡布局 / 蓝牙钥匙自愈 / 未解锁门禁迭代区间，产物 `dist/随行_蓝牙数字钥匙_v4.9.30.apk`。

## v4.9.29（versionCode 89，归档占位）
- 无独立变更日志留存；属 v4.9.27~v4.9.31 能量卡布局 / 蓝牙钥匙自愈 / 未解锁门禁迭代区间，产物 `dist/随行_蓝牙数字钥匙_v4.9.29.apk`。

## v4.9.28（versionCode 88，归档占位）
- 无独立变更日志留存；属 v4.9.27~v4.9.31 能量卡布局 / 蓝牙钥匙自愈 / 未解锁门禁迭代区间，产物 `dist/随行_蓝牙数字钥匙_v4.9.28.apk`。

## v4.9.27（versionCode 87，归档占位）
- 无独立变更日志留存；属 v4.9.27~v4.9.31 能量卡布局 / 蓝牙钥匙自愈 / 未解锁门禁迭代区间，产物 `dist/随行_蓝牙数字钥匙_v4.9.27.apk`。

## v4.9.26（versionCode 86，开机自启 / 调试模式 / WiFi 省电 / 自适应轮询；v4.9.24~v4.9.26 区间累计改动）
- **开机自启**：新增 `BootReceiver`（BOOT_COMPLETED / QUICKBOOT_POWERON / MY_PACKAGE_REPLACED），只要「近车自动解锁」或「离车自动上锁」任一开启即拉起 `NearUnlockService`；服务返回 `START_STICKY`，被系统回收后自动重建。真机重启验证：未打开 App 即由接收器拉起服务并自动重连车机
- **调试模式开关（默认关闭）**：新增 `carctrl/debug_mode`。关闭时 `MainActivity` 的 bleSelfTest / bleScanOnce / carCheck / carDump / bleDiag 五个 adb 诊断入口、`BeaconMeasureReceiver` 广播采样全部忽略并打日志；开启后可用。新增 `debugGet` / `debugSet` 接口与「高级选项 → 调试模式」入口
- **BeaconMeasureReceiver 加固**：门禁顺序改为「先校验调试模式，再校验发送方 uid」，并容忍部分 ROM 下 adb 广播 uid=-1 的情况（此时必须调试模式已开）
- **后台检测间隔 → 链路断开重连退避**：删除手工设置轮询间隔的入口（`bleIntervalRow` 与 `bleAutoInterval` 交互），改为显示固定策略「3→5→8→12→18→25→30 秒自动重连」
- **WiFi 省电判据**：`NearUnlockService.sampleWifi()` 读 WiFi RSSI，≥-70dBm 判定在家 → 暂停主动探测（30 秒一轮慢检）；< -77dBm（迟滞）或 WiFi 断开 → 立刻恢复探测；已连链路时若车在旁（≥-80dBm）则维持链路保证自动解锁。新增「高级选项 → WiFi 省电判据」申请定位权限（Android 12+ 读 WiFi RSSI 需定位权限）。真机验证：授权后连 WiFi 时 BLE 探测完全停止，无连接请求
- **自适应轮询**：链路保持时按 RSSI 分档 2s / 4s / 10s，信号比上次强 ≥5dB 立即回到 2s，靠得越近解锁越灵敏、离得越远越省电

## v4.9.25（versionCode 85，归档占位）
- 无独立变更日志留存；属 v4.9.24~v4.9.26 开机自启 / 调试模式 / WiFi 省电 / 自适应轮询迭代区间，产物 `dist/随行_蓝牙数字钥匙_v4.9.25.apk`。

## v4.9.24（versionCode 84，归档占位）
- 无独立变更日志留存；属 v4.9.24~v4.9.26 开机自启 / 调试模式 / WiFi 省电 / 自适应轮询迭代区间，产物 `dist/随行_蓝牙数字钥匙_v4.9.24.apk`。

## v4.9.23（versionCode 83，复审修复）
- `isSessionValid()` 改为「有已认证会话且链路在」即视为可用，不再按 5 分钟 TTL 判过期（否则链路健在但界面显示「待认证」，与「点击直发」的新逻辑矛盾）；TTL 判据保留为 `isSessionFresh()` 仅诊断用
- 小组件「网络 ⇄ 蓝牙」切换广播补令牌校验（此前任意 App 可切换控车通道）
- 通知抖动：链路态 RSSI 量化到 5dBm 一档、距离取整到米，避免每 2 秒因 ±1dBm 重建通知

## v4.9.22（versionCode 82，修双链轮询、取消控车二次认证与确认弹窗；v4.9.20~v4.9.22 区间累计改动）
- **修双链 bug**：`NearUnlockService` 在服务被重复启动时，`scheduleImmediateCheck` 会额外起一条自续期链，实测 RSSI 轮询变成 1 秒一次（两条链各 2 秒）。引入 `loopGen` 代数：`startLoop()`/`shutdown()` 递增，旧链跑完发现代数过期即不再续期；即时探测改为一次性执行、不参与续期
- **取消控车二次认证**：`connect()` 只要 GATT 链路在就复用会话，不再按 5 分钟 TTL 提前重握手；控车失败（车机拒绝，多为会话过期）时原地 `forceRenewSession()` 补认证后立刻重发，只有补认证也失败才重建整条链路。近车自动解锁同理，不再预认证
- **取消「是否执行」弹窗**：普通指令（解锁/闭锁/车窗/寻车…）点一下直接下发；仅 `warn` 高风险指令（开尾门等）保留一次确认，文案改为「高风险指令，请确认车辆周围无人、无障碍」
- 真机实测：解锁点击 → 复用会话 → 车辆 9000 确认，全程 0.36 秒；链路连续保持 4 分钟以上（含灭屏 150 秒），RSSI 每 2.07 秒一次，无断链、无重认证

## v4.9.21（versionCode 81，归档占位）
- 无独立变更日志留存；属 v4.9.20~v4.9.22 双链修复 / 取消二次认证 / 确认弹窗迭代区间，产物 `dist/随行_蓝牙数字钥匙_v4.9.21.apk`。

## v4.9.20（versionCode 80，归档占位）
- 无独立变更日志留存；属 v4.9.20~v4.9.22 双链修复 / 取消二次认证 / 确认弹窗迭代区间，产物 `dist/随行_蓝牙数字钥匙_v4.9.20.apk`。

## v4.9.19（versionCode 79，蓝牙长效连接 + 安全与功能缺陷修复）
- **核心：蓝牙长效连接（解决“车机不广播 → 自动解锁抓瞎”）**
  - 旧实现等车机 BLE 广播（`scanLowPower`）来判定在场，但车机广播占空比极低、常常完全不广播，扫描长期 0 候选；且 `scanLowPower` 的 `lowPower` 参数从未被读取，低占空比适配实际没生效
  - 改为以「主动建链」作为在场判据：`BleEngine.connectDirect(mac, budgetMs)` 对已学地址直连 + 9000 双向认证，实测约 3.5s 可完成；不再依赖广播
  - `NearUnlockService` 改为自续期循环 `linkTick()`：已连则每 2s 读一次 RSSI（兼探活）；断开按 3/5/8/12/18/25/30s 退避重连；权限/蓝牙关闭 10s 重试；无钥匙 20s 重试
  - 解锁判定：RSSI ≥ -65 需**持续 6s** 才解锁（防路过误开）；解锁后 3 分钟冷却
  - 上锁判定：链路断开后持续 90s 不在场才走 `maybeAutoLock()`（且云端确认未落锁），避免出 GATT 覆盖边缘反复抖动
  - 新增 `renewSession()`（链路在、会话过期时原地重握手，不重连 GATT）、`pingLink()`、`isLinked()`、`learnedMac()`；地址池未绑定时仍回落一次扫描发现，成功后永久直连
  - 新增 prefs：`link_state/link_at/link_rssi/link_msg/link_since/link_connects/link_drops/link_events`（最近 40 条事件），新增 `ApiBridge` `bleLink` 接口输出 `linkStatus` JSON
- **安全修复**
  - 桌面小组件命令改为令牌校验：`WidgetLogic` 生成并校验 `w_tok`，四个 `exported=true` 的 Provider 不再接受任意 App 广播控车（此前任意应用发广播即可解锁车门）
  - `MainActivity` 删除 `bleTest`/`acTest`/`bleCloudProvision` 三个外部可触发的调试入口；`carDump`/`bleDiag` 保留但不再打印 VIN、carId 等原始车辆档案
  - `BeaconMeasureReceiver` 改用 API 34 `getSentFromUid()`（旧写法 `Binder.getCallingUid()` 在广播里恒为自己进程）
  - 应用凭证移出源码：`ApiBridge` 从 `assets/appkeys.json` 读取，`web/server.js` 从 `local/keys/appkeys.json` 读取；仓库只留 `appkeys.example.json` 模板。缺失时给出明确提示而不是静默失败
- **功能缺陷修复**
  - `BleEngine.execute` 加 try/finally 复位 busy（此前一次异常永久卡死后续所有控车）
  - `BleEngine.log` 加 64KB 上限 + 同步（此前 StringBuilder 无界增长，后台路径从不 drain）
  - `BleGattClient`：`sendLock`/`closing` 分离，`close()` 不再被在途 `send()` 阻塞十几秒；`onServicesDiscovered` 去掉 GATT 回调线程里的 `Thread.sleep(350)`，优先认准 `NOTIFY_UUID` 只订阅选定特征
  - `BleScanner`：`lowPower` 真正生效（LOW_POWER + MATCH_MODE_STICKY + MATCH_NUM_ONE_ADVERTISEMENT）；`discoverVehicles` 普通扫描不再无条件覆盖更强的命中
  - `NearUnlockService.onStartCommand` 已运行分支改为真正排一次即时复核（此前注释说复核、代码直接 return）
  - `ApiBridge`：修 `exec` 中 `cid` 三元两支相同且未用；控制轮询加 25s 总预算（此前 40×500ms + 请求耗时无上限）；`readAsset` 改 `ByteArrayOutputStream`；响应拼接改 `StringBuilder`
  - `saveState` 距离为负时显示“距离未知”（此前显示 `-1.0米`）
- **工程**
  - 出包脚本补齐 Windows 侧等价流程（aapt2 → javac → d8 → 打包 → zipalign → apksigner，含 appkeys 注入）
  - `android/app/build.gradle` 版本对齐 79/4.9.19、去掉 debug 签名、补 `jniLibs.srcDirs`；两个 gradle 文件顶部加“非构建入口”警告（用 Gradle 出包会缺 assets 与 .so）
  - 新增 `tools/checkpoint.ps1`（存档）、`tools/rollback.ps1`（回退，回退前自动打保险 tag）
  - `.gitignore` 补 `assets/appkeys.json`（构建生成副本）
  - 产物：`dist/随行_蓝牙数字钥匙_v4.9.19.apk`（38.4MB）

## v4.9.18（versionCode 78）
- 系统蓝牙已配对/GATT 历史候选提到直连优先级第 2 位；陌生设备探测收紧到 RSSI ≥ -70 且无其它候选时
- `BleScanner.discoverVehicles()` 合并已配对候选与精确 MAC 硬件过滤扫描；MIUI 灭屏扫描限制处理
- 实测确认：车机常态不发可被 Android 扫描器捕获的广播（45s 全扫描 61 包车机 0 包；精确地址硬件过滤扫描 0 包；按 MAC 直连却一次成功），自动连接只能依赖已认证地址池直连；`BleEngine` 已学地址池直连失败后 3 次重试（间隔 1.2s）、扫描窗口 1.8s→2.5s、总超时 22s→36s
- 三维诊断通道（配对表 / dumpsys / 反射 Binder.dump）+ 30s 缓存；`ApiBridge.cloudBleProbe()` 与 `BleBridge.startAutoBind` 云端探测兜底候选（仍须 9000 认证才入池）
- 新增 `BeaconMeasureReceiver` 本机诊断入口；独立工作区 `Suixing-Key` 建立，`local/` 自包含依赖全部 gitignore

## v4.9.16 ~ v4.9.17（versionCode 76 ~ 77）
- 诊断补全完整蓝牙认证日志与钥匙证书状态（`krIndex`、`hasCertificate`、有效期），手机端不连电脑即可取证
- 精确 MAC 硬件过滤扫描与优先直连路径调整；补齐 MIUI 覆盖安装后丢失的运行时权限
- 认证失败定位：逐帧比对 v4.7.2 与当前 `BleEngine.authenticate/installCertificate` 流程完全一致 → 排除 App 代码回归，根因指向数字钥匙凭据与车机端不匹配

## v4.9.15（versionCode 75）
- App 端全自动发现 → 本机数字钥匙双向认证（9000）→ 自动绑定闭环，彻底无需电脑或手输 MAC
- 云端 `/app2/api/user/cars` 实测不下发 BLE MAC；绑定后 `scanByMacs()` 使用官方同款 `setDeviceAddress` 精确硬件过滤，灭屏后台可用

## v4.9.12 ~ v4.9.14（versionCode 72 ~ 74）
- 彻底移除全部写死默认车机 MAC；改用已学地址池 `vehicle_macs` 直连优先 + 无过滤/服务 UUID 过滤扫描 + 协议探测
- 新增手动绑定入口 `bleBindMac` / `bleClearMac` 与系统已配对候选读取；建链超时放宽至 22s
- 三层无硬编码地址来源落地：已学地址池直连 → 过滤扫描 + 协议探测 → `BleScanner.systemCandidates()` 读系统已配对车机；只有 SELECT AID 返回 SGA 才入池

## v4.9.11（versionCode 71，tag `v4.9.11`）
- 按用户要求移除所有兜底默认地址，扫描全局串行锁，后台近车服务与手动建链互斥；Git 仓库初始化，源码与文档按标准入库

## v4.9.10（versionCode 70，BLE 回退到 v4.7.2 实测可用行为）
- 车系自动识别链路收敛：补齐蓝牙扫描参数、`pickVehicle` 打分、默认地址与 `NearUnlockService` 轮询流程

## v4.9.9 ~ v4.9.6（versionCode 69 ~ 66，蓝牙扫描排障）
- 定位到扫描占空比被改低、误存非车机 MAC；一度改成纯服务 UUID 识别 + 协议校验

## v4.9.5（versionCode 65，云端下载钥匙「未完全下载」修复）
- `Clou钥匙标识Provisioner` 加全局串行锁，轮询由 8 次加到 30 次（约 90 秒），排队码 11111/103/0x2b67 继续等待

## v4.9.4（versionCode 64，完整回退系统级改造）
- 用户反馈车机不认钥匙、不能点火/感应解锁，完整回退系统级改造（autoConnect、静默扫描、BootReceiver、守护闹钟等全部停用/移除）；修复 RSSI 不刷新

## v4.9.3（versionCode 63，归档占位）
- 曾尝试开机自启系统托管；无独立变更日志留存，随后在 v4.9.4 完整回退。

## v4.9.2（versionCode 62，修重装后蓝牙连不上）
- 根因：降级安装被 MIUI 清数据导致已学车辆 MAC 丢失，`ensureSystemConnect()` 与 `BleBackgroundScan.start()` 无 MAC 直接跳过
- 新增 `BleScanner.DEFAULT_VEHICLE_MAC` 与 `knownMac()`，prefs 为空时兜底回退并覆盖保存，重装后无需开车扫描即可恢复系统托管重连 + 静默扫描（注：兜底默认地址已在 v4.9.11 按用户要求彻底移除）
- 真机实测：静默扫描启动 → 系统托管自动连上车辆 → MTU=251 → 订阅数 1，断开后自动重连成功

## v4.9.1（versionCode 61，修重装后蓝牙连不上）
- 新增 `BleScanner.saveMac()`：手动连接扫描到车立即落盘（认证失败也保留）；`NearUnlock` 发现车辆即持久化并把系统托管指向真实地址；`MainActivity.onResume` 重新触发一次即时近车检测
- 新增 `--ez bleScanOnce true` 纯扫描诊断（`CarCtrlScan` 日志）

## v4.9.0（versionCode 60，滑动/切页卡顿优化 + 120Hz 支持）
- 原生 `MainActivity`：去掉 WebView 的 `LAYER_TYPE_HARDWARE` 改 `LAYER_TYPE_NONE`；新增 `applyHighRefreshRate(true/false)` 按 `Display.getSupportedModes()` 申请 120Hz，onResume 申请 / onPause 还原；`setCacheMode(LOAD_DEFAULT)`
- 前端 CSS：关闭全局毛玻璃回读、登录页大模糊与噪点覆盖层；卡片过渡只留 transform；`.page` 切换动画改 `pgIn .18s`；`.content` 加 `touch-action:pan-y; will-change:scroll-position; contain:layout style`
- 前端 JS：滚动期间/页面隐藏/非车况页跳过 `renderer.render`，像素比 1.4→1.25；`bleRefresh`（3s 轮询）重写为差异写入避免周期性重排；新增 `window.__perfHz(ms)` 帧率探针
- 真机实测：rAF 117~122Hz；车况页连续滑动 870 帧 / Janky 10（1.15%），约 119fps；五标签切页 512 帧 / Janky 17（3.32%，静置时 LTPO 降回 60Hz）
- 教训：`adb install -r -d` 降级安装会被 MIUI 卸载并清空登录态、KeyStore 钥匙与本地设置，此后禁止降级安装

## v4.8.2（versionCode 59，审计第 2/3/4/5 项收口；v4.8.0~v4.8.2 区间累计改动）
- **第 2 项 Android 12+ 后台 FGS 限制**：`NearUnlockService.start()` 改返回 boolean；`BleScanReceiver` 启动失败走 `wakeFallback()`（立刻 `ensureSystemConnect()` + `AlarmManager` 1.5s 后拉起前台服务 + 高优先级可点击通知 + 诊断记录）；Manifest 增 `SCHEDULE_EXACT_ALARM`
- **第 3 项 未实装接口**：`setCar` 多车切换 UI、`capabilities` 云端可控指令行、`driving` 轨迹官方日汇总、切蓝牙模式前 `bleHasKey` 检查与自动云端下载、控车前 `blePrepare` 预初始化；删除无调用方的 `BleEngine.control()`
- **第 4 项 迷你小组件状态同步**：`WidgetLogic.saveCarStatus` 按发动机/熄火字段同步 `mini_engine_on`，按锁态同步 `mini_locked`
- **第 5 项 BLE 状态语义**：`BleEngine` 拆 `isGattConnected()` / `isSessionValid()`，`state()` 返回 `connected/linked/connecting/idle`；前端按三态显示（已连接会话有效 / 链路已连接待认证 / 正在移交系统托管）
- 真机安装 v4.8.2：启动无 JS 异常；轨迹页官方日汇总 143 条·754.5km；控车页显示「蓝牙链路已连接 / 待双向认证」

## v4.8.1（versionCode 58，归档占位）
- 无独立变更日志留存；属 v4.8.0~v4.8.2 后台 FGS 唤醒兜底 / 多车切换 / BLE 三态语义迭代区间。

## v4.8.0（versionCode 57，归档占位）
- 无独立变更日志留存；属 v4.8.0~v4.8.2 后台 FGS 唤醒兜底 / 多车切换 / BLE 三态语义迭代区间。

## v4.7.9（versionCode 56，代码审计修复）
- 移除相册面板顶部「车外拍照/车内拍照」按钮行，拍照入口只保留控车页 03 车辆控制
- 修复扫描命中唤醒 StartService 反复打断在途 BLE 链路（`onStartCommand` 幂等 + 即时检查节流 + shutdown 不再停静默扫描）
- 修复 MainActivity 返回键 `evaluateJavascript` 返回值带引号导致 `__androidBack` 永远不生效；补齐 Android 13+ `POST_NOTIFICATIONS` 申请
- 修复空调小组件状态 key 不一致（`w_ac_on` vs `ac_on`）；退出登录清空偏好时保留 `ctrl_mode`；`setCar` 切车用旧 VIN 查 funCode 串配置
- 修复 `NearUnlockService` 解锁冷却无条件生效、跳过判定后 2 分钟节流；`BleGattClient` CountDownLatch 每次连接重置 + send/connect/close 同步；Manifest `usesCleartextTraffic=false`

## v4.7.8（versionCode 55，远程拍照入口修复）
- 问题：远程拍照并入控车网格后被 `bleCmdAllowed` 整组过滤，蓝牙模式下三项全部消失
- 修复：拍照/相册（c.photo 或 action==='photos'）始终走 `cloudCmdAllowed` 且 quick=false；真机验证 `mode=ble n=9 photo=outer:true,in:true`

## v4.7.7（versionCode 54，功能筛选改为只信 funCode + 系统托管重连补全）
- 筛选：删除车况字段兜底（低配车车况也有天窗/座椅加热字段但功能不存在），`featureAllowed(cmd)` 改为 `activeControlPages().length>0 && funSwitchOnByCmd(cmd)===true`，无 funCode 一律不显示
- 蓝牙系统托管：`BleGattClient.connectAuto()` + `isAutoPending()`；`BleEngine.ensureSystemConnect()` 幂等挂起；`NearUnlockService.checkOnce` 每轮先 ensureSystemConnect，`refreshRssi()` 补读 RSSI，失败后 release 再重新挂起

## v4.7.6（versionCode 53，功能筛选与按 VIN/配置码下发 funCode）
- 筛选根因修复：`candidates.filter(featureAllowed)` 传对象而非 cmd 字符串导致全放行，改为 `c => featureAllowed(c.cmd)`；时序修复先写 `__lastCarStatus` 再 parseFunCode/筛选；严格模式优先车况字段证据，否则按 funCode 开关
- 按 VIN 下发：`ApiBridge.cars()` 按 vin 存 `funCode_<vin>`；`state()` 优先当前 VIN；`setCar()` 切车同步 vin/funCode；前端新增 `refreshFunCode()`
- 真机验证：`strict=true keep=4/5 dropped=空气净化`

## v4.7.5（versionCode 52，修登录「获取验证码没反应」+ 车内拍照入口）
- 根因：顶层语句 `$('photoEntry').onclick = openPhotos;` 引用 HTML 中不存在的元素，抛 TypeError 导致整个 `<script>` 从此处中断，后续 sendBtn/loginBtn/tabbar 绑定与 `enterApp()` 全部不执行
- 修复：加空值保护；`sendCode` 增加「发送中…」即时反馈 + 32s `Promise.race` 超时兜底；相册面板新增车外/车内拍照按钮与 `shootFromAlbum()`；构建目录改为全新 `build/v4_7_5` 避免旧 class 残留
- 排查方法：正则提取 HTML 所有 `id=` 与 JS 所有 `$('x')`/`getElementById('x')` 求差集，快速定位顶层 null 引用（语法检查能过但运行时中断）

## v4.7.4（versionCode 51，静默保活 + 国内规范化 + 精简）
- 改造 1 `autoConnect` 静默保活：`connectGatt(ctx, false)` → `true`；`NearUnlockService` 断链/远距分支不再 release，保留挂起等系统静默重连
- 改造 2 PendingIntent + MAC 过滤静默扫描：新增 `BleBackgroundScan` / `BleScanReceiver`，服务启动即 start，两开关都关则不唤醒；API `bleBgScan{enable}`
- 改造 3 电池优化白名单：新增 `PowerOpt` 与 `blePowerOpt`/`blePowerOptRequest`，诊断增加「电池白名单」检查项
- 规范化与精简：`allowBackup=true→false`、`BLUETOOTH_SCAN` 加 `neverForLocation`；删除零引用残留类；新增 `ByteUtil` 收敛 4 处重复实现；`EngineSelfTest.run()` 139 向量接入 `bleSelfTest` 的 vectors 子字段（真机 passed=139 failed=0）

## v4.7.3（versionCode 50，油量口径 + 后台开关独立性 + 省电扫描）
- 油量百分比修复：新增统一 `fuelPercent(d)`，有升数时用 `升数 ÷ 手动油箱容量 ×100`（默认 50L，范围 20~150L），三处全部改调用；新增 `repaintFuel()` 立即重绘
- 后台两开关独立性修复：`NearUnlockService.onStartCommand` 不再无条件 `putBoolean(PREF_ENABLED,true)`，两开关都关立即 `stopSelf`、`START_NOT_STICKY`
- 自定义检测间隔：`auto_interval_sec`（15~86400s，默认 60），API `bleAutoInterval{seconds}` + 前端设置行，低于 60s 红字提示耗电
- 省电扫描：`BleScanner.scanLowPower`（LOW_POWER + MATCH_MODE_STICKY + 单包，2.2s 短窗口）；已连接车辆直接复用连接读 RSSI
- 发动机运行拦截：`BleEngine.executeAuto(m,cmd,runningGuard)` 安全闸，点火/行驶中一律阻断自动解锁

## v4.7.0 ~ v4.7.2（versionCode 47 ~ 49，归档占位）
- 无独立变更日志留存；v4.7.2 为用户提供的旧版实测可用基线（蓝牙扫描参数、`pickVehicle` 打分与 `NearUnlockService` 轮询流程），其 BLE 行为在 v4.9.10 被逐项恢复。

## v4.6.9（versionCode 46，引力域全系车型 + 混动续航）
- 权威来源：官方前端 `CAR_MODELS`（10 款官方车模）+ `detectModelKey`；判断依据从 `carName` 改为车况里的 `seriesCode`/`carUniqueCode`（`carConfCode` 兜底）
- 车型库 11 条（C211/C281/C281_P/C589/CD569/S202/S203/S311/S311_P/S311MCA/V301 无模型），10 款 GLB 全打包进 `assets/3D`，glb 改 DEFLATED（18MB→13MB），APK 38.6MB
- 混动续航 `renderHybrid()` 按车端真实字段与动力类型显示纯电续航/综合续航/电量三格；燃油车自动隐藏
- 真机验证：车型卡正确识别「UNI-V / 轿车·燃油·C281 / 车架代号识别」+ 4 个特有功能标签，C281 车模加载正确

## v4.6.8（versionCode 45，登录界面重做）
- 登录页主品牌改为中性名「随行」+ 抽象车形标识（去掉品牌大标与「官方接口接入」字样），柔光渐变 + 玻璃卡片表单 + 胶囊验证码按钮，深浅色各一套
- 保留明确提示「请用长安汽车账号登录」与「长安汽车账号绑定的手机号」占位符；页面 title 改「随行 · 车辆控制台」
- 约定：登录页品牌中性化但必须保留「长安汽车账号」账号提示

## v4.6.7（versionCode 44，归档占位）
- 无独立变更日志留存；属 v4.6.6~v4.6.9 界面精简与登录页中性化迭代区间。

## v4.6.6（versionCode 43，UI 精简）
- 控车页蓝牙钥匙区菜单精简为高级折叠区：表层只留钥匙状态、连接状态、近车自动解锁/离车自动上锁两开关与 7 个日常控车按钮；6 个低频按钮（云端下载钥匙/检查有效性/重新认领申请/清除钥匙/诊断/协议自检）与操作日志收进折叠区
- 真机验证：展开/收起正常、诊断仍可点、锁车/解锁表层按钮 9000 确认

## v4.6.5（versionCode 42，**安全加固版**）
- **背景**：用户发现分享 APK 会泄露内置兜底钥匙（assets 明文 `chan_key.txt`），分享 APK = 送车钥匙
- **删除内置钥匙**：物理删除 `chan_key.txt`；`DigitalKeyRepository` 删除 `ensureBuiltInKey()`；`BleBridge` 无钥匙时经 `ensureKey(force)` 云端下载；build.sh 打包主动排除 `chan_key`/`*.vk1`/`session_seed.json`
- 关键前提验证：删除前先实测云端 mTLS 下载可用，确认删内置不会锁死
- 真机验证：清除钥匙后不自动本地恢复；点「云端下载钥匙」成功云端签发安装；再次清除后直接点解锁 → exec 自动触发云端下载 → 用新钥匙完成蓝牙认证并收到多个 9000 ACK
- **约定：本 App 钥匙只能经云端 mTLS 下载，绝不再内置任何钥匙于 APK**

## v4.6.4（versionCode 41，APK 26.2MB）
- **修复小组件点击 ANR**：`WidgetLogic` 在 `PendingResult.finish()` 前等待网络/蓝牙指令完成（最长 48s）超过系统 10s 广播超时；改为广播主线程立即 `finish()`，实际工作交给进程级共享守护线程池 `TASK_POOL`/`WATCHDOG_POOL`，并清掉线程泄漏
- **钥匙到期检测 + 自动补下载**：`DigitalKeyRepository` 新增 `not_before`/`not_after`；`BleBridge.ensureKey(ctx, force)` 无钥匙或到期时自动云端认领/下载并导入，KEY_LOCK 串行去重；`bleExec` 与 `NearUnlockService` 执行前均调用
- **离车自动上锁**：`NearUnlockService` 新增 `auto_lock_enabled` 开关与 10 分钟冷却；蓝牙断开/超范围时经云端车况判定熄火且未落锁才网络下发 `LockDoor`，可独立开启
- **性能/精简**：共享守护线程池；原生库 DEFLATE 压缩 + `extractNativeLibs="true"`，APK 33.7MB→26.2MB
- 真机复测：桌面连点「锁车」5 次无 ANR，5 条 LockDoor 全部收到车辆 9000 确认；钥匙有效期显示与自动补下链路验证通过

## v4.6.3（versionCode 40，归档占位）
- 无独立变更日志留存；属 v4.6.2~v4.6.4 近车服务与小组件稳定性迭代区间。

## v4.6.2（versionCode 39，通道切换 + 近车自动解锁服务）
- 网页端快捷控车加「云端/蓝牙钥匙」切换 + 左上角蓝牙连接状态胶囊；控车页重排（01 车辆指挥舱 → 02 蓝牙钥匙 → 03~07 车门/动力/尾门/灯光/拍照）
- 桌面小组件 `WidgetLogic` 按 `ctrl_mode` 支持 BLE 下发（看门狗 48s；启动/熄火仍走云端）
- 近车自动解锁服务改为每 60 秒检测、断开释放旧连接并在下轮扫描重连、成功解锁 3 分钟冷却；RSSI 平滑 + 距离阈值（≥-55 紧贴 / -55~-65 1~2m / -65~-75 2~5m / <-75 远，`NEAR_RSSI=-65`）

## v4.6.1（versionCode 38，🚗 真车蓝牙认证成功并解锁）
- 定位到认证帧字段布局错误：随机数段与校验段顺序颠倒 → 写证书前 6A88、写证书后 6A80 的真正原因
- 修正后：装证书后不重选 AID，用同一 SGA 立即再认证（失败才第二轮重选 AID 兜底）
- 真机首次打通自研 App 蓝牙解锁：`AUTH` → 车回 `5F37 + 9000` → 「✅ 双向认证成功」→ `frameOperate` 解锁 → 车回 9000 确认；随后上锁复测同链路成功，解锁+上锁双向闭环
- 结论：该方案属 G+D Digital Key 的 BLE 对称钥匙（CyWall + kcom/证书 + SGA 挑战），非 CCC 3.0，路线成立

## v4.5.0（versionCode 36，蓝牙控车成功校验与超时阻断）
- **关键根因 bug**：对照原始 smali `si.b` 发现 `BleGattClient.send()` 的 0x9000 校验条件写反（`flags & 0x08 == 0` 才必须校验 9000；旧 Java 写成 `!= 0` 才校验），导致认证帧误等超时、控车帧任意应答都当成功；已修正
- 新增 `BleGattClient.connect(long timeoutMs)` 建链+服务发现+MTU 共用 deadline；`BleEngine` `COMMAND_TIMEOUT_MS=25000`/`CONNECT_TIMEOUT_MS=12000`，`execute()` 全流程 deadline，成功必须收到 9000 确认
- `BleBridge.status()` 增加 `connected/state/lastResult/lastError/timeout/eventAt`；前端蓝牙卡新增车辆连接提示与 3s 定时状态刷新，按钮执行中禁用并提示「超过25秒自动中止」
- MainActivity 测试入口 `--es bleTest UnLockDoor|LockDoor`（只允许解锁/上锁）；真机实测车不在旁时 25.0s 整返回超时阻断

## v4.4.0（versionCode 35，诊断结构化去噪）
- 根因：`BleBridge.diag()` 把引擎累积的全部 info 级历史日志整段写入 `log` 字段，前端全量展示，成功码与历史超时被当成错误
- 修复：`BleEngine` 新增 `isConnected()`；`diag()` 改为结构化返回 `ready/permissions/bluetoothEnabled/keyReady/connected/backend/nativeLoaded` + `checks[]` + `issues[]`，`filterIssues()` 只挑真异常；前端逐条渲染 ✓/✕ 检查项，未连接车辆明确标注「非错误」；新增命令行入口 `--ez bleDiag true`

## v4.3.0（versionCode 34，云端自助签发全链路打通）
- 推翻 v4.2.0 的「SMS 门槛」误判：`reqVkey 受理成功` = OWNER_SHARE_ALL_AUTH 申请受理成功；`validType=SMS` 只是钥匙认证方式标记，与下载验证无关
- 真找出并修复两个 bug：`extractJson()` 用第一个 `}` 截断嵌套 JSON → 改括号配对+字符串转义感知扫描；`post()` 见第一个 `}` 就 break → 改读到 chunked 终止块。补齐 `getNotDownloadVkeyInfo`，删除错误的 `validType=SMS` 拦截
- 真机验证：`reqVkUpdate code=0` 完整返回；`reqVkey 受理成功` 受理；`reqVkDownload` 轮询 3 次拿到；`⑤ 完成 krIndex=8`、`cloudProvision={"ok":true,"imported":true}`。云端自助签发 + 本地导入全打通，无需短信验证码

## v4.2.0（versionCode 33，钥匙写入修复 + 云端认领/申请）
- 修复「钥匙写入异常」：根因是 native `storageWrite` JNI 反调 `SecureStorageImpl` 类缺失（v4 移除第三方组件 后）；移植同名类 + CyWall 构造时 attach，真机 `prepare={"ok":true}`
- 云端下载推进至 mTLS 可用：`registerSdk` 成功、`reqVkey` 返回受理；新增 `bleCloudProvision` 接口与前端「云端认领/申请钥匙」按钮
- 核心目标由内置已签发钥匙达成：ready=true, native CyWall, prepare ok, 139/139 向量

## v4.1.0（versionCode 32，CyWall 门面 + BLE GATT + 蓝牙 UI）
- 源码新增：`CYWALLController.java`（自有 JNI 门面）、`engine/cywall/{CyWall,JavaCyWall,CyWallProbeService}.java`、`ble/{BleGattClient,BleEngine}.java`；`ApiBridge.dispatch` 新增 9 个 ble* 接口；Manifest 蓝牙权限 + 运行时申请；打包原生库与许可证
- 小卡片修复：`WidgetLogic.handleCmd` 加 9s 看门狗 + 立即重绘 + 广播 finishOnce；`ApiBridge` 增加 widget 短超时构造（8000ms）；错误文案识别登录过期；`widget_bar_info.xml` 开 30min 定时刷新
- 前端控车页顶部新增「蓝牙直连」卡片（状态/初始化/诊断/自检/清除/7 条指令），版本号 4.1.0
- 纯 Java 协议层 139 组回归向量全部通过（新增 `PlainCodec`/`CsrCodec`/重写 `FrameCodec`）
- 真机自检：`nativeLoaded=true`、CyWall 原生探针通过

## v4.0.0（versionCode 31，全站审计 + 安全修复 + 正式版发布）
- 对比度审计（真实浏览器 5 页双主题 + 弹窗/toast/展开面板/相册）：修复空调关闭态选中文字对比度、浅色舞台状态胶囊与 chips、次要文字色、体检评分色等
- **严重安全漏洞修复（server.js）**：实测 `/server.js`、`/session.json`、`/../session.json`、`/index.html.bak_solar`、`/API.md` 全部 200 可下载，且 `ACAO:*` 允许任意网页读取与调用 `/api`（可被 CSRF 控车）；改为静态文件严格白名单（仅 `index.html`、`js/three/*.js`、`3D/*.glb`、`3D/thumbs/*.jpg`）+ 路径前缀校验、Host 白名单、API Origin 同源校验、删除 `ACAO:*`、加 `nosniff`、favicon→204
- 其他：重复 id 0、134 个静态 id 全存在、无未定义 onclick；内联 favicon 消除 404；发布正式版，签名与包内容全通过

## v3.3.2（versionCode 30，轨迹页文字对比度修复 + 车体图去掉三块车窗）
- 轨迹首卡 `.tr-hero` 原为深底白字，浅色晨光底上看不清；在 `solar_override.css` 补充 light 全部改深色、橙色选中态
- 车体图删除 3 个 `.glass` 元素（前风挡/全景天幕/后风挡）
- 验证：light/dark 轨迹页与胎压区截图，computed color 均达高对比；`.tire-car .glass=0`

## v3.3.1（versionCode 29，车头廓形修正）
- 用户反馈「车头没这么尖」：车头改宽圆饱满廓形，大灯沿宽前肩外扩，后视镜改 edge 色；网页端 bootstrap 令真实浏览器显示 SOLAR 晨光

## v3.3.0（versionCode 28，胎压车图重绘 + 网页端主题引导修复）
- 根因：网页端从未写入 `html[data-theme]`，只有 Android 端 `MainActivity` 用 `evaluateJavascript` 注入，浏览器里所有 SOLAR 主题规则全部不命中
- 修复：在 `<head>` 注入主题引导脚本（默认 light，可读 `localStorage.sg_theme`）；`theme-color` 改 `#FAF9F6`
- 胎压车图：重写 `.tire-car` SVG（viewBox 140x240，108px 宽），渐变车漆 + 玻璃座舱 + 贴合前角大灯刃 + 贯穿尾灯 + 腰线机盖筋线 + A柱后视镜 + 四轮，四轮随真实胎压告警切 `.warn` 变红发光
- 验证：desk 真实无主题注入浏览器下 `theme=light`；APK 签名+versionCode 28+内容全通过

## v3.2.0（versionCode 27，车况页「STATUS ATELIER 仪表台」重构）
- 6 段编号模块（01 能量与续航 / 02 车况速览 / 03 快捷控车 / 04 座舱气候 / 05 胎压监测 / 06 车辆诊断），语义色 `--mcolor`/`--mtint`
- 新增显示：油量刻度条 + 状态文案 + 满油续航推算、门锁状态行 + 灯光实时 chips、体检评分 conic 环、胎压车体俯视 SVG 映射 + 压力条 + 异常计数
- 新增功能：空调一键场景三预设（一键清凉 1/22°/4档、恒温舒享 0/24°/3档、一键暖舱 2/26°/4档）复用 `acExec`/OpenAir 协议
- 验证：真实浏览器双主题各 3 段截图，fullRange=611km / gauge=62% / 已落锁 / 1 项胎压异常 / score=100 / quick4 全部真实，无横向溢出

## v3.1.0（versionCode 26，控车页「COMMAND DECK 指挥舱」重构）
- 顶部状态仪表（油量环 SVG + 车门/车窗/尾门/空调四状态 + 车牌 + 更新时间），随 `applyStatus` 真实车况渲染
- 5 分组带编号色标（`data-c` 语义色 + `data-n` 01-05），指令从 3 列方格改横向控制条（>430px 双列）；17 条命令字符串完全不变
- 双主题真实渲染截图确认

## v3.0.2（versionCode 25，迷你圆钮缩小）
- `widget_mini.xml` 按钮 86dp→62dp、padding 12→10dp、marginTop 8→6dp、文字 13sp→11sp、drawablePadding 2→1dp；预览同步约束 SVG 图标尺寸

## v3.0.1（versionCode 24，维保卡片配色微调）
- 维保 hero 从紫/粉紫改暖金琥珀系：数字 `#C97A18`、底渐变 `#FFFFFF→#FFF7EA`、柔光 `rgba(224,148,46,.22)`、进度条 `#E0942E→#F7C66B`、warn 底 `#FFF7EC→#FBE6CC`；dark 版数字 `#F0B760`

## v3.0.0（versionCode 23，晨光玻璃 SOLAR GLASS 全端重构）
- 设计立场：暖白基底 + 四角彩色柔光 + 功能分类语义色 + 统一几何图标（拒绝通用 AI 紫渐变，编辑式排版，克制动效）
- 16 个图标全部重绘（统一 24 网格 / stroke 1.9 / 圆角端点 / 光学配平）；控车按标准重组 5 类（车门车窗 / 动力空调 / 尾门 / 灯光鸣笛 / 远程拍照，17 条 cmd 不变）
- 小卡片全部重绘为暖白底 + 五光十色橙蓝紫光带 + 淡彩底分类色按钮；三布局文字改深墨 + 分类色数值
- 双主题各 4 页浏览器验收；修复维保进度条「紧急」误显绿的问题，按 warn/bad 映射橙/红渐变

## v2.3.0（versionCode 22，夜航玻璃拟态 Nocturne Glass）
- 参考 glassmorphism 规范重做全端 UI：夜航深色毛玻璃（blur 40-60px + saturate 180%）、方向性光照、大圆角 16-24px、香槟金 `#E4B863` 唯一强调、2.5% 噪点、弹簧动效
- 通过覆盖层 `work/glass_override.css` 注入真源，不动 HTML/JS 结构；小卡片 drawable 全部重做为夜航玻璃
- 关键坑：构建期会用前端真源覆盖 `assets/index.html`，UI 改动必须落在真源

## v2.2.0（versionCode 21，桌面卡片白色简约 + 五光十色 & 迷你条改启动/熄火）
- 彻底弃用深蓝科技风，改白底卡片 + 顶部橙→黄→青光带 + 白色描边图标 + 深色文字
- 每个功能独立彩色渐变（解锁绿 / 锁车蓝 / 启动橙 / 熄火珊瑚 / 尾门紫 / 寻车粉），车况数值分色
- 迷你条功能由「锁/解锁切换」改为「启动/熄火切换」，按 `mini_engine_on` 状态显隐两个按钮

## v2.1.0（versionCode 20，桌面小卡片深蓝玻璃质感）
- 三卡渐变提亮、圆角 24→28dp、描边高光边，按钮/圆钮改渐变，新增顶部玻璃高光层；大卡主数值改青蓝强调

## v2.0.3（versionCode 19，车牌按箭头下移）
- 保持尺寸 0.40×0.128、z=2.10、rotation.x=0，仅将前牌 y 由 -0.20 下移至 -0.26；动态调参 4 组确认无穿帮

## v2.0.2（versionCode 18，车牌二次修正居中填满黑框）
- 测量牌照框 3D 范围后动态调参，选 `PlaneGeometry(0.40,0.128) @ (0,-0.20,2.10) rotation.x=0`，3.125 比例匹配国标与 512×164 canvas，居中填满黑框、四周黑边均匀、无缺口

## v2.0.1（versionCode 17，修 3D 车牌「变形」缺口）
- 根因：v1.6.0 车牌下缘探到格栅鼻梁凸起，加 0.2 仰角导致下缘后缩被遮挡形成三角形缺口
- 修复：geo 0.38×0.118 → 0.35×0.109，前牌上移前移、rotation.x 0.2→0；CDP 表面采样 + 动态调参截图验证

## v2.0.0（versionCode 16，彻底移除蓝牙 + UI 全新改版 + 深浅色自适应）
- 用户决策：蓝牙达不到原车钥匙效果 → 彻底移除（源码/二进制/UI/权限全删），APK 35MB → 2.6MB；无旧实现残留、无 native 库
- UI 全新改版：深色沉浸 + 玻璃拟态 + 渐变高光 + 发光环 + 微动效；全中文；深浅色跟随系统
- **小组件真根因**（此前误判为裸 `<View>` 与「没添加实例」）：logcat 抓到 `Error inflating class TextView ... IllegalArgumentException: a needs to be followed by a multiple of 7 floats. However, 5 float(s) are found` —— vector 图标 pathData 的椭圆弧命令 `a` 参数连写，MIUI 严格解析器拒绝；修复 5 个 `wg_ic_*.xml` 后桌面大卡完整渲染
- 真机闭环：发现 Android WebView 的 `prefers-color-scheme` 页面加载时固定，新增 `html[data-theme=dark/light]` 强制覆盖 + `MainActivity.injectTheme()` 在 onPageFinished/onConfigurationChanged 注入，不重启即时跟随系统；小组件点击直发解锁不跳 App、指令执行成功

## v1.8.4（versionCode 15，纯 Java 协议层补齐与对拍准备）
- 核对原生库 33 个 JNI 函数签名，发现并修正 v1.8.4 Java 多处布局错误（帧外层 55AA+seq+len+tag、frameAuth 首字节 0x83、scp03/u2fMacInput 总长公式、长度边界）
- 新增 `PlainCodec`、`CsrCodec`，重写 `FrameCodec`；独立探针 APK 跑 139 组向量与 native 逐字节一致（passed=139 failed=0）
- 结论：模拟器路线彻底封死（无蓝牙 HAL，且 houdini 转译不了 CyWall 混淆原生引擎，触发钥匙即 SIGSEGV），BLE 必须 ARM 真机

## v1.8.3（versionCode 14，协议去痕迹启动）
- 梳理原生库导出符号（35 个 JNI 函数），确认帧结构为「固定头+长度+CRC16+尾部标记」纯字节封装，AES/SCP03 回调 Java 层，可用纯 Java 等价替代
- CRC16 确认算法为 CRC-16/MAXIM（poly 0x8408 / init 0xffff / xorout 0xffff，check "123456789"→0x906E）；新增 `Crc16`/`FrameCodec`/`Scp03Mac` 三个纯 Java 类
- 真机对拍决定性验证：新增 `bleSelfTest` 与「引擎自检」按钮，5 组向量与 so 逐字节一致

## v1.8.2（versionCode 13，真机复测与令牌修复）
- 真机复测：蓝牙「点击没反应」根因非 bug——初始化已秒返回，安全引擎就绪、本机钥匙有效；20s 超时是车不在旁。小组件「不显示内容」是刷新时机与桌面实例问题，provider 注册与广播均正常
- 修复磁盘会话过期 44h：用 refresh_token 刷新写回；App 内部靠 `ensureToken()` 自愈；`session_seed.json` 保持空模板

## v1.8.1（versionCode 12，蓝牙初始化与小组件修复）
- `WidgetProvider`/`WidgetMiniProvider` 在 `onUpdate` 内用 `goAsync` 保持车况刷新线程生命周期
- `LegacyBleEngine` 增加显式 `prepare()`，通过独立线程完成 CyWall init / 钥匙注入 / 会话初始化；页面新增「初始化蓝牙」诊断按钮；`sendControl` 对 `ok:false` 显示错误并支持网络回退重试

## v1.8.0（versionCode 11，自主领域层改造）
- 新增 `key/DigitalKeyMaterial`、`DigitalKeyRepository`、`provision` 状态机/客户端、`ControlDispatcher`；BLE 适配器与 UI 解耦
- 钥匙仓库使用 Android Keystore AES-GCM（v2 alias，IV 由 Keystore 生成），修复 v1 真机报错 `Caller-provided IV not permitted`
- 车况/控车/小组件通道统一：车况页新增快捷控车，页面与三种小组件支持网络/蓝牙切换；`ApiBridge` 新增 `bleStatus`/`bleImport`/`bleClear`/`bleProvision`/`controlMode`/`control`；移除打开原厂 App 入口
- 验证：真机确认车况数据、钥匙自动加密导入、网络与蓝牙切换成功；自动开通私有安全通道未接入（`bleProvision` 返回 `CHANNEL_UNAVAILABLE`）

## v1.7.0（versionCode 10，早期技术验证 PoC 与蓝牙钥匙突破）
- 关键突破：打通「云端注册 → 对账认领 → 申请 → 下载 → 导出钥匙串」自助链路，全程不需要 root 权限；开通后导出钥匙串
- 方案定案：接入第三方蓝牙安全组件采用「原生库 + 门面类」方式，JNI 符号按完整包名静态绑定，门面类保留其全限定名即可正常绑定
- 踩坑：第三方组件的门面类位于默认包，反射取类名时不能加 `defpackage.` 前缀；其方法签名以 JNI 导出为准，参数类型必须逐一对应
- `ApiBridge.dispatch` 新增 `bleInit`/`bleHasKey`/`bleExec` 三分支，`BleBridge.java` 反射调用门面；真机验证 `bleHasKey=ok:true has:true` 全链路通

## v1.6.0（versionCode 9，车牌 / 蓝牙授权码 / 多款小组件）
- 车牌偏大偏上修复：前牌 0.44×0.14 → 0.38×0.118、位置调整，CDP 采样与截图迭代
- 蓝牙钥匙根因定论：原厂蓝牙钥匙走加固 SDK 原生桥（`OSApp`/`BlueCmd`），WebView 无此桥且凭证不可导出；云端 `queryOwnerKey` 查的是云端记录而非手机本地钥匙。将 30 项授权码由只读列表改为可点击控车按钮（`BLE_CMD_MAP` 映射 11 项到真实 exec 通道），无对应项标「需原厂App」不放假按钮
- 多款小组件：抽 `WidgetLogic.java` 共享逻辑，3 个 provider（大卡 4×4 / 迷你 2×2 圆形锁·解锁切换 / 横条 4×2 四键），均 PendingIntent 广播直发不跳 App
- 真机实测：车况真实数据、控车「闪灯」端到端 RSA 下发成功、0101 开锁授权项映射下发成功

## v1.5.0（versionCode 8，桌面卡片实时车况）
- `widget_carctrl.xml` 车况区新增三列（剩余油量/可续航/总里程）+ 两列（电瓶电压/胎压 kPa），`minWidth250/minHeight210dp`、`targetCell4x4`、`updatePeriodMillis=1800000`（30min 系统兜底）
- `WidgetProvider.java` 重写：车况缓存写 SharedPreferences，点车况区 `ACTION_REFRESH` → `goAsync` 线程 `dispatch("status")` 解析并刷新；`ApiBridge.status()` 调 `WidgetProvider.syncFromApp()` 联动
- 三种刷新：点车况区 / App 前台 status 联动 / 系统 30min

## v1.4.0（versionCode 7，轨迹 + 桌面卡片 + 车牌校正）
- 轨迹接口 `POST /appserver/api/cardata/historyTrack` 实测可用（142 段）；`historyTrackDetail` 本车返回「此车型不支持行车轨迹功能」，逐点轨迹降级为起终点示意；新增第 6 Tab 轨迹（Canvas 地图）
- 桌面卡片 `WidgetProvider.java`：五项指令（解锁/锁车/启动/开尾门·关尾门/寻车）通过 PendingIntent 广播 + `goAsync` + `ApiBridge.dispatch` 直发，不启动 Activity；`build.sh` 改为先 aapt2 生成 R.java 再 javac
- 车牌：前牌 `(0,-0.205,2.087) rot.x=0.2`，后牌 `(0,-0.175,-2.112)`，尺寸 0.44×0.14；顶点采样注意 Int16 量化需 /32767

## v1.3.0（versionCode 6，前端整页重写 + 3D 联动 + 弹层修复）
- 根因：`MainActivity` 无 `WebChromeClient` → WebView 吞 `confirm`/`prompt`，控车点击静默失败；双保险：原生 `WebChromeClient`（AlertDialog 兜底）+ 前端自研 `UI.confirm`/`UI.prompt` 返回 Promise
- 固定 App 外壳：html/body fixed、`#app` flex、appbar + `.content` 独立滚动 + 5 Tab 底栏，返回键交 `window.__androidBack()`
- 3D 联动：`applyStatus` → `applyCarVisual` 驱动车门/车窗/后备箱/引擎盖/灯光层/车轮/路面；按需渲染；车漆只替换 `CarPaint_*` 面板，保留黑色轮毂/饰条；ACESFilmic 色调映射
- `server.js`：`carcheck` 精简为 2 请求，`exec` pin 回落 `session.pinCode`，`state` 增 `pinSet`，免刷新名单

## v1.2.2（versionCode 5，空调卡片扩展）
- 空调卡片扩展：模式分段（自动 0 / 制冷 1 / 制热 2 / 通风 3）、温度 −/+（18~32°C）、风量 −/+（1~8 档），下沉官方 `OpenAir`/`CloseAir` 指令；`server.js` `exec` 与 `ApiBridge.exec` 同步支持 `params`；实测 `CloseAir(airStatus=0)` 受理返 taskId

## v1.2.1（versionCode 4，车况页空调开关卡片）
- 车况页 hero 卡下方新增「空调」开关卡片：读 `airStatus` + `airConditioningSetTemperature`；切换 confirm 后调 `exec(openair/closeair)` 并 2.2s / 6.5s 两次回读

## v1.2.0（versionCode 3，智能维保真实接口落地）
- 接口梳理：智能维保为内置 H5 微应用，接口 `m.iov.changan.com.cn/mt/uc/api/maintenance/{next,history}`（GET，头 `X-VCS-User-Token` + `vcs-app-id: inCall`）
- `server.js` `maintInfo` 重写为真实接口（`mileLeft/dayLeft/maintainMile/advices/records`，history type=20 剔除并按 historyId 合并）；维保页重做为苹果风卡片网格（主卡/三格/零部件健康/时间线/记录）；`ApiBridge.java` 同构重写，去掉旧估算逻辑

## v1.1.0（versionCode 2，隐私清空 + 版本号标准化）
- 清理最大泄露源：`assets/session_seed.json` 原含真实 token/refresh/账号/VIN/carId/控车码，全部置空；构建脚本删除 `cp session.json→seed` 注入行
- 前端删除备注说明；车牌去掉假值改为「未设置」可点编辑；「我的」页车型/车漆/连接/手机号/VIN/油箱未登录时全部中性空值；油箱 prompt 去掉默认容量提示
- 版本号由两段 `1.0` 改为标准三段 `1.1.0`，versionCode 1→2，三处统一；APK 全文件真实信息 0 命中

## v1.0.0（versionCode 1，原编号 v1.0；首个独立 APK）
- 首个可用版本：账号登录、车辆列表、车况读取、远程控车与 3D 车模四件事跑通
- 车况：全量解析车辆状态字段（续航 / 里程 / 油量 / 门窗 / 灯光 / 胎压），油量按剩余升数配油箱容量换算百分比
- 控车：车门、车窗、尾门、灯光、鸣笛等基础指令，RSA-OAEP(SHA-256, MGF1-SHA256) 信封下发，token 到期前自动刷新
- 车模：按车型匹配 GLB 模型，随车况联动车身姿态，车牌按真实比例贴片
- 产物：`CarCtrl_v1.0.apk`
