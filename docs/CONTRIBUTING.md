# 协作与版本规范

## 单一真源原则

- **界面**：Kotlin + Jetpack Compose，全部在 `android/app/src/main/kotlin/com/changan/carctrl/ui/`。新增页面加在 `Pages.kt` 的页面表里，不新建 Activity。
- **设计令牌**：颜色、圆角、间距统一从 `SxTokens` 取，禁止在组件里写死色值，见 [设计规范.md](设计规范.md)。
- **3D 渲染**：C++ 内核在 `android/app/src/main/cpp/`（`sx_gl.cpp` 绘制、`sx_gltf.cpp` 模型解析），Kotlin 侧只通过 `SxGlView` 下发状态，不直接碰 GL。
- **数据层**：`ui/CarData.kt` 是车况字段的唯一聚合点，所有页面读同一个 `CarState`，不要在页面里各自解析 JSON。
- **原生依赖**：最小 SDK、签名密钥、原生伴生库与 CyWall 许可放在 `local/`（整个目录已 gitignore，不入库不上传）。
- **调试脚本、截图与临时产物**：留在 `scratch/`、`research/` 或工作区之外，不入库。

## 分支策略

- `main`：始终对应当前可安装、已签名验证的稳定版本（当前 v5.2.7）。
- `feature/native-ui`：Compose + C++ GL 重构线，已合入发布，后续大改版继续在此演进。
- `feat/*`：功能开发；`fix/*`：缺陷修复；`refactor/*`：整理重构。
- 仅在真机验证通过的提交打标签，如 `git tag v5.2.7`；tag 会触发 GitHub Actions 自动出包与发布。

## 提交信息（Conventional Commits）

```
<type>(<scope>): <subject>

type: feat | fix | docs | style | refactor | perf | test | build | chore
scope: ble | cloud | ui | widget | gl | api | build | docs
```

示例：

```
fix(ble): prioritize learned vehicle address pool over unfiltered scanning
feat(widget): six-button 2x3 grid with unified light-blue style
docs: document cloud API paths and auth
```

## 发布前检查

1. `pwsh -File tools\sdd-check.ps1`：版本号、CHANGELOG 条目、文档索引一致性
2. 构建并签名：`gradle -p android :app:assembleRelease`
3. `git status` 干净；`git diff --cached` 无凭证、无签名文件、无大二进制
4. 真机覆盖安装（只 `adb install -r`，禁止降级）并过一遍 [BUILD.md](BUILD.md) 的验收清单
5. `pwsh -File tools\publish.ps1 -VerName x.y.z -VerCode N` 归档、打 tag、推送

## 文档同步

改动涉及下列内容时，同一次提交里更新对应文档，不留「代码已改、文档没改」的状态：

| 改动 | 要更新 |
|---|---|
| 版本号 / 构建方式 / 依赖 | `docs/BUILD.md`、`README.md` |
| 云接口路径、认证、字段 | `web/API.md` |
| 颜色、圆角、组件用法 | `docs/设计规范.md` |
| 小组件布局与信息 | `docs/设计规范.md` 第 6 节、`README.md` |
| 用户可见行为 | `CHANGELOG.md`（顶部新增条目） |
