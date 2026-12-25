# 构建前资源准备：把仓库真源（web/ 与 local/native/）铺到 android 模块的打包目录。
# 本地与 GitHub Actions 共用：pwsh -File tools\prepare-assets.ps1
# 私密件（应用凭证）不写入仓库，由环境变量 SX_APPKEYS_JSON 注入或本地已存在则保留。
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$assets = Join-Path $root 'android/app/src/main/assets'
$libs = Join-Path $root 'android/app/src/main/libs'

function New-Dir([string]$p) { if (-not (Test-Path $p)) { New-Item -ItemType Directory -Path $p -Force | Out-Null } }
function Copy-All([string]$src, [string]$dst) {
    if (-not (Test-Path $src)) { return 0 }
    New-Dir $dst
    $n = 0
    Get-ChildItem -LiteralPath $src -Force | ForEach-Object {
        Copy-Item -LiteralPath $_.FullName -Destination $dst -Recurse -Force
        $n++
    }
    return $n
}

New-Dir $assets
New-Dir (Join-Path $assets 'js')
New-Dir (Join-Path $assets '3D')
New-Dir $libs

# H5 登录页与前端资源
Copy-Item -LiteralPath (Join-Path $root 'web/index.html') -Destination (Join-Path $assets 'index.html') -Force
$jsCount = Copy-All (Join-Path $root 'web/js') (Join-Path $assets 'js')

# 3D 车型库（只取 glb，缩略图不参与打包）
$glb = Get-ChildItem -LiteralPath (Join-Path $root 'web/3D') -Filter *.glb -File -ErrorAction SilentlyContinue
if ($glb) { $glb | ForEach-Object { Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $assets '3D') -Force } }

# 原生库与证书材料
# 注意：libc++_shared.so 由 NDK 与 -DANDROID_STL=c++_shared 提供，复制进来会与 CMake 产物在
# mergeNativeLibs 阶段撞成「2 files found with path lib/arm64-v8a/libc++_shared.so」，因此跳过。
function Copy-Libs([string]$src, [string]$dst) {
    if (-not (Test-Path $src)) { return 0 }
    New-Dir $dst
    $n = 0
    Get-ChildItem -LiteralPath $src -Recurse -File -Force | ForEach-Object {
        if ($_.Name -eq 'libc++_shared.so') { return }
        $rel = [System.IO.Path]::GetRelativePath($src, $_.DirectoryName)
        $target = if ($rel -eq '.') { $dst } else { Join-Path $dst $rel }
        New-Dir $target
        Copy-Item -LiteralPath $_.FullName -Destination $target -Force
        $n++
    }
    return $n
}
$libCount = Copy-Libs (Join-Path $root 'local/native/libs') $libs
$nrCount = Copy-All (Join-Path $root 'local/native/assets') $assets

# 应用级凭证：CI 由 Secrets 传入；本地已有文件则保留不动
$injected = $false
if ($env:SX_APPKEYS_JSON) {
    Set-Content -LiteralPath (Join-Path $assets 'appkeys.json') -Value $env:SX_APPKEYS_JSON -Encoding utf8 -NoNewline
    $injected = $true
}

$hasKeys = Test-Path (Join-Path $assets 'appkeys.json')
Write-Host ("prepare-assets: glb={0} js={1} libs={2} native-assets={3} appkeys={4}{5}" -f `
    ($(if ($glb) { $glb.Count } else { 0 })), $jsCount, $libCount, $nrCount, `
    ($(if ($hasKeys) { 'present' } else { 'missing' })), ($(if ($injected) { '(injected)' } else { '' })))
