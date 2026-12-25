// 随行 · 原生（Compose）构建 —— 迁移分支使用
// 版本锁步：AGP 9.3.0（内置 Kotlin 支持）+ Compose BOM 2026.02.01（见 .sdd.yaml dependency_lock）
// 注意：AGP 9 起自带 Kotlin 扩展，不能再单独 apply org.jetbrains.kotlin.android，否则扩展名冲突。
plugins {
    id("com.android.application") version "9.3.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10" apply false
}
