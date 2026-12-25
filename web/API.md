# 云端接口与认证

> 面向二次开发与自建服务端的接口说明：列出随行用到的全部云端路径、请求方式、认证方式与关键字段。
> **凭证一律不入库**：`appId / appSecret / clientSecret / 用户 token / 钥匙材料` 由本机 `local/keys/appkeys.json` 与运行时登录态提供，本文只写字段名与占位符。
> 代码对照：Android 侧 `ApiBridge.java`（`dispatch(action, args)` 路由），本地调试服务 `web/server.js`（同名路由，便于 PC 复现同一调用链）。

---

## 0. 两类通道

| 通道 | 域名 | 认证方式 | 用途 |
|---|---|---|---|
| 应用网关 | `https://incallapi.changan.com.cn` | 请求参数带 `token=<access_token>`，公共头 `vcs-app-id` 等 | 登录、车况、控车、体检、轨迹、相册 |
| 车主服务网关 | `https://ostsp.changan.com.cn` | 请求头 `sign/nonce/timestamp/appid`（SHA-256 签名） | 蓝牙钥匙授权表、车主钥匙、V2 控车备用通道 |
| 维保微应用 | `https://m.iov.changan.com.cn` | 请求头 `X-VCS-User-Token` | 智能维保（下次保养 / 历史记录） |
| 数字钥匙下载 | `https://dck3.iov.changan.com.cn` | mTLS 双向证书 + 车辆钥匙会话（Keystore 保存的密钥材料） | V2 钥匙签发与下载（`CyWallProbeService`，独立进程） |

---

## 1. 通用约定

- 传输：`HttpURLConnection`，表单 `application/x-www-form-urlencoded`；少数接口用 GET。
- 公共请求头：

| Header | Value |
|---|---|
| Accept | `application/json, text/plain, */*` |
| vcs-app-id | `inCall` |
| X-Requested-With | `cn.com.changan.cvim` |
| response-form | `json` |
| User-Agent | `okhttp/4.12.0` |

- 参数拼接：key/value 各自 `URLEncoder.encode(x,"UTF-8")`，`k=v` 用 `&` 连接。
- 返回外层统一 `{code, msg, data}`，`code=0` 为成功；`data` 偶为 JSON 字符串，需要二次解析。
- token 生命周期：`access_token` 有效期 7200 s，过期用 `refresh_token` 续期；两者与 `expires_at` 一起落本机（Android 侧 Keystore 加密，桌面调试侧写会话文件）。

---

## 2. 账号与车辆

### 2.1 发短信验证码
```
POST /api/sms/sendAuthcode
body: phone=<手机号>
resp: { code, msg }
```
> 同一号码 60 s 内重复请求会被云端拒绝，客户端按 `msg` 原文提示，不自行判断「已下发」。

### 2.2 登录（手机号 + 验证码）
```
POST /app2/api/oauth2login/token/stageOne
body: mobile=<手机号>&vercode=<验证码>
resp: { code:0, data:{ access_token, refresh_token, expires_in:7200, ... } }
```

### 2.3 登录（扫码）
扫码登录走开放平台授权码换 token 的同一套 OAuth2 流程，回调后拿 `code` 换 `access_token`（客户端已内置，凭据可自带 `appKey` 覆盖）。

### 2.4 刷新 token
```
GET https://m.iov.changan.com.cn/cac/api/v1/oauth2/refresh_token
    ?client_id=<client_id>&refresh_token=<refresh_token>
```
> `client_id` 是公开参数，放 `appkeys.json` 的 `refreshClient` 字段。

### 2.5 车辆列表
```
POST /app2/api/user/cars?type=0&token=<token>
resp: data[] → { carId, vin, plateNumber, seriesCode, carType, ... }
```
- `carId` 是后续所有接口的主键。
- `plateNumber` 是车牌的真实来源（车况接口里没有车牌字段）。
- 车型识别用 `vin / seriesCode / carConfCode`，客户端据此选 3D 模型与能量布局（燃油 / 混动）。

---

## 3. 车况

```
POST /appserver/api/index/getCarData
     ?carId=<carId>&loading=false&ErrorAutoProjectile=false&token=<token>
```
- `data` 为空时改 GET 重试；`data` 可能是字符串，需要二次 parse。
- 取 `carStatus` / `status` / `data` 节点作为状态体。

衍生接口：

```
GET/POST /app2/api/car/location?carId=<>&token=<>                    # 位置
GET/POST /app2/api/driving?carId=<>&token=<>                         # 行驶数据
GET/POST /appserver/api/car/getControlActionHistory?carId=<>&token=<> # 控车历史
```

---

## 4. 控车

### 4.1 取 pinVerifyCode
```
POST /app2/api/control/createPinVerifyCode
body: token=<access_token>
resp: { code:0, data:"<pinVerifyCode>" }
```

### 4.2 取车辆 RSA 公钥
```
GET /app2/api/v2/security/key?carId=<carId>&moblie=&token=<access_token>
resp: { code:0, data:"<Base64(X509 SubjectPublicKeyInfo)>" }
```

### 4.3 指令信封与加密
明文 JSON：

```json
{
  "pinVerifyCode": "<4.1 返回>",
  "cmd": "<指令名>",
  "type": "<同 cmd>",
  "pin": "<用户控车码>",
  "wifiPassword": ""
}
```

加密：`RSA/ECB/OAEPPadding`，`OAEPParameterSpec(SHA-256, MGF1, SHA-256, PSpecified.DEFAULT)`；密文 `Base64(NO_WRAP)` 作为 `s` 参数。控车码 `pin` 由用户在「控车」页填写并保存在本机，云端校验失败会返回明确 `msg`。

### 4.4 指令名表

| 动作 | cmd | 动作 | cmd |
|---|---|---|---|
| 解锁 | `UnLockDoor` | 闭锁 | `LockDoor` |
| 开车窗 | `OpenWindow` | 关车窗 | `CloseWindow` |
| 车窗留缝 | `WindowSlit` | 天幕翘起 | `SkyWindowLiftUp` |
| 天幕全开 | `OpenDormer` | 关天幕 | `CloseDormer` |
| 开尾门 | `OpenTrunk` | 关尾门 | `CloseTrunk` |
| 远程启动 | `OpenEngine` | 远程熄火 | `CloseEngine` |
| 开空调 | `OpenAir` | 关空调 | `CloseAir` |
| 鸣笛寻车 | `RemoteSearchCar` | 闪灯 | `FlashLight` |
| 鸣笛 | `Whistle` | 车外拍照 | `photograph` |
| 车内拍照 | `InCarPhoto` | | |

> 车型专属指令（尾翼等）不在固定表里：运行时读 `getControlInfo` 返回的能力码，匹配 `Wing / Spoiler` 等关键词后动态加入「其他」分组；能力码不支持的项在界面上过滤掉，不放无效按钮。

### 4.5 执行
```
POST /app2/api/v3/control/execute
     ?carId=<>&token=<>&isNev=0&s=<密文>[&<附加参数>=<value>…]
resp: { code:0, data:{ taskId:"..." } }
```
附加参数与密文 `s` 平级逐个拼进 URL（空调就是靠这个带参）。

### 4.6 轮询结果
```
POST /api/car/getControlInfo
body: token=<>&carId=<>&id=<taskId>&isNev=0
resp: { code:0, data:{ handleStatus:"Completed"|"Failed", handleStatusDesc } }
```
最多 40 次 / 500 ms 一次；车辆休眠时不会立刻回执，客户端按「已下发，稍后确认」放行（硬超时 25 s）。

### 4.7 空调参数
```
开空调: cmd=OpenAir  params: airStatus=1, temperature=18~32, windPower=1~8, airModel=0自动/1制冷/2制热/3通风
关空调: cmd=CloseAir params: airStatus=0
```
空调开着时改模式/温度/风量会 1.4 s 防抖后重下发一次；关着时只存本机，提示「开启后生效」。

---

## 5. 车况字段（`getCarData`，实测约 167 项）

| 类别 | 字段 |
|---|---|
| 车门锁 | `driverDoorLock` / `passengerDoorLock` / `leftRearDoorLock` / `rightRearDoorLock`（0=锁） |
| 车窗 | `diverWindow`（原文拼写）/ `passengerWindow` / `leftRearWindow` / `rightRearWindow`（0=关） |
| 开合件 | `trunk`、`hood`、`lockedStatus` |
| 胎压 | `lfTyrePressure` / `rfTyrePressure` / `lrTyrePressure` / `rrTyrePressure` |
| 油量 | 剩余升数 `fuelLeftover`；百分比 `remainingFuel`；`oil`；续航 `remainedOilMile`；总里程 `totalOdometer`；平均油耗 `fuelConsumption100km` |
| 充电（混动） | `chargeStatus` / `chargerStatus` / `batteryChargeStatus`、`chargingGunConnectionState`、`chargDeltMins` / `chargeTime` |
| 电耗（混动） | `powerConsumption100km` / `avgPowerConsumption` / `hundredPowerConsume` |
| 灯光 | `lowBeam` / `highBeam` / `positionLamp` / `frontFogLight` / `rearFogLight` / `leftTurnSignal` / `rightTurnSignal` |
| 其他 | `checkTime` / `deviceTime`、`lat` / `lng`、`speed` / `vehicleSpeed` |

> 满油续航不由服务端下发，客户端按 `remainedOilMile ÷ (remainingFuel/100)` 换算，油箱容量在「我的 → 能量参数」可调（默认 50 L）。

---

## 6. 车辆体检

```
POST /appserver/api/carcheck/getCheckResult   body: carId=<>&token=<>
POST /appserver/api/carcheck/getCheckList     body: carId=<>&token=<>
POST /appserver/api/carcheck/getAllCheckItem  body: carId=<>&token=<>
POST /appserver/api/carcheck/getCheckDetail   body: carId=<>&token=<>&checkHistoryId=<>
```
- `getCheckResult`：`{status, score, normalCount, riskCount, faultCount, checkTime, details:[{系统组, child:[{itemName,itemCode,status,detectValue,mapValue,normalValue,suggest}]}]}`。
- `getCheckList`：最近 10 次体检；`getAllCheckItem`：官方项目字典（底盘 / 电器 / 动力）。

---

## 7. 智能维保

```
GET https://m.iov.changan.com.cn/mt/uc/api/maintenance/next
    ?carId=<>&appVersion=<>&token=<>
GET https://m.iov.changan.com.cn/mt/uc/api/maintenance/history
    ?currentPage=1&pageSize=50&carId=<>&token=<>
Header: X-VCS-User-Token: <token>
        vcs-app-id: inCall
        Language: zh_CN
        Accept: application/json, text/plain, */*
        Request-Id: <uuid4>
```
- `next.data`：`totalMile` / `mileLeft` / `dayLeft` / `maintainMile` / `maintainTime` / `updateTime` / `historyId`；`advices[]` 为零部件健康建议（`maintenanceCode / maintenanceName / advise / emergencyLevel / nextMileage / nextTime / remainPercentage`）。
- `history.data.list[]`：`historyId / maintainTime / maintainMile / dealerName / type / maintainItem`；`type=0` 授权服务商、`type=10` 第三方维保、`type=20` 系统预测的下次计划（客户端剔除）。

---

## 8. 轨迹

```
POST /appserver/api/cardata/historyTrack        表单 {token, carId}
POST /appserver/api/cardata/historyTrackDetail  表单 {token, carId, isNev:2, mapType:"GCJ02", drivingHistoryId}
```
- 列表 `data[]`：`drivingHistoryId`、`startTime / endTime`、`spendTime`(分钟)、`mileage`(km)、`avrgSpeed`、`oil`(L)、`score`、`startAddressName / endAddressName`、`startGpsPoi / endGpsPoi`（`"经度,纬度"`，GCJ-02）。
- 日期参数会被忽略，一次返回全部历史；筛选在本地按 `startTime` 做（今天 / 昨天 / 近 7 天 / 全部）。
- 逐点详情对部分车型返回 `code=7 此车型不支持行车轨迹功能`，此时用起终点坐标画示意，并在界面标注「非逐点路径」。

---

## 9. 远程相册

```
GET /appserver/api/file/getMediaFilesByUserIdAndCarId
    ?pageIndex=<0..>&pageSize=<n>&carId=<carId>&token=<token>
resp: { code, msg, list:[{ id, name, url, thumbnail, task_id, time }] }
```
- 车外与车内共用这一个接口：文件名带 `_F_ / _D_ / _R_ / _P_` 的是车外四方位，无标记的算车内。
- 客户端按页聚合（最多 5 页 × 200 条），相册标题显示「已扫 N 条」，避免只取第一页导致「车内永远 0」。
- 缩略图按 `quality=0.6&scale=0.4` 压缩，大图 `http:` → `https:` 重试。

---

## 10. 蓝牙钥匙云服务（OSTSP）

网关 `https://ostsp.changan.com.cn`（`apiHost=cc2`，环境 `0=生产`）。

| 路径 | 参数 | 用途 |
|---|---|---|
| `/driverCenter/bluetoothKey/v1/api/app/queryAllAuthList` | `userToken` | 30 项授权指令表 |
| `/driverCenter/bluetoothKey/v1/api/app/queryOwnerKey` | `userToken, vin` | 车主钥匙 |
| `/driverCenter/bluetoothKey/v1/api/app/queryShareKey` | `userToken, vin` | 我分享出去的钥匙 |
| `/driverCenter/bluetoothKey/v1/api/app/queryShareToMeKeyTwo` | `userToken, vin` | 分享给我的钥匙 |
| `/openService/oscarcontrol/car/api/V2/carControl` | `vin, cmd…` | 云端 V2 控车（备用通道） |
| `/openService/oscarcontrol/car/api/getTaskIdResult` | `taskId` | V2 任务结果 |

### 10.1 请求头签名
```
timestamp = 当前毫秒时间戳
nonce     = 6 位随机串（ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678）
appid     = <appId>            # local/keys/appkeys.json
clientId  = vin
sign      = SHA256(
              "appId=<appId>&clientId=<vin>&nonce=<nonce>&timestamp=<timestamp>&"
              + 按 key 升序拼接的 "k=v&"
              + "appSecret=<appSecret>"      # local/keys/appkeys.json，不入库
            ).toUpperCase()
```
> 参与签名的参数集合必须与实际发送的一致：多一个或少一个 `vin` 都会返回 `1002 签名错误`。

### 10.2 授权指令码

`0101` 开锁、`0102` 闭锁、`0103/0104` 升/降窗、`0105/0106` 开/关行李箱、`0107/0108` 启动/熄火、`0109~010B` 寻车、`0110` 手机蓝牙连接、`0111` 遥控泊车。

### 10.3 数字钥匙下载（mTLS）
- 域名 `https://dck3.iov.changan.com.cn`，双向证书认证，客户端证书与私钥由云端签发后存 Keystore。
- 下载流程：`reqVkey` 申请（`authType=PERM_ALL` 含启动、`keyType=KEY_OWNER` 车主全权限）→ 轮询 `reqVkDownload` → 拿到 `downloadIds` 后逐项下载并落盘加密。
- 云端返回空 `downloadIds` 表示该账号在该车下没有可下载的钥匙，需要先在车厂 App 完成签发。

---

## 11. 客户端路由对照

| action | 对应接口 |
|---|---|
| `login` / `sms` | 2.2 / 2.1 |
| `cars` | 2.5 |
| `oaStatus` / `status` | 3 |
| `control` / `exec` | 4.3–4.6 |
| `carcheck` | 6 |
| `maintInfo` | 7 |
| `trajectory` | 8 |
| `photos` | 9 |
| `bleAuthList` / `bleOwnerKey` | 10 |

> 所有调用都带硬超时（建链 36 s、指令 25 s），并把超时呈现为「可能已下发」而不是无限等待。
