# 安全与凭证规范

## 红线（不可违反）

1. **APK 永不内置数字钥匙**。早期版本曾出现 `assets/chan_key.txt` 明文 `CHANVK1`，等于「分享 APK = 交出车钥匙」，已物理删除；Gradle 打包与 `.gitignore` 均排除 `chan_key*` / `*.vk1` / `session_seed.json`。钥匙只能通过云端 mTLS 签发下载到本机，并存入 Android Keystore AES-GCM 加密存储。
2. **任何凭证不入库**：账号 token、refresh_token、手机号、控车码 PIN、`CHANVK1` 钥匙串、真实车况快照、`*.cywall` 许可、`*.jks` 签名密钥、`.env`。
3. **私有二进制与凭证分开对待**：`local/native/libs/` 的原生库与 `local/native/assets/*.cywall` 是运行必需件，按 `.gitignore` 白名单入库以便他人可构建；签名密钥（`local/signing/`）、应用凭证（`local/keys/`）与 SDK 一律不入库。第三方二进制源码不在本仓库，仅按 JNI 约定的门面类公开。

## Git 防线

`.gitignore` 已忽略整个 `local/` 与上述全部文件类型。提交前执行：

```powershell
git add -A
# 检查暂存区是否含敏感文件名
git diff --cached --name-only | Select-String -Pattern 'chan_key|\.vk1|\.jks|\.cywall|\.so$|session\.json|carstatus_raw|local/'
# 检查内容
git grep -nE 'CHANVK1:[A-Za-z0-9]|access_token|client_secret' --cached
```

若命中，立刻 `git reset HEAD <file>` 并加入 `.gitignore`，不要提交后靠后续 commit 删除（历史里仍会残留）。

## 已做的加固

- `AndroidManifest.xml`：`allowBackup="false"`、`usesCleartextTraffic="false"`、蓝牙扫描 `neverForLocation`。
- `web/server.js`（仅本地联调用的可选服务）：静态文件白名单、Host/Origin 校验、移除 `ACAO:*`，防止泄露会话与跨站 CSRF 控车。主客户端不依赖它运行。
- 登录页品牌中性化为「随行」，仅保留「请用长安汽车账号登录」账号归属提示。
- `BleEngine` 只把通过「本机数字钥匙双向认证 9000」的地址写入本地地址池，防止误存普通 BLE 设备或他人车辆地址；代码内无任何写死车机 MAC。

## 如已误发 APK 或误提交凭证

1. 立刻在车机「数字钥匙管理」吊销对应钥匙并重新云端签发。
2. 撤销/刷新账号 token 与控车码。
3. 若凭证进入 Git 历史，先改密/吊销（rotations 优先于清理历史），再按仓库策略重写历史并强制推送。
