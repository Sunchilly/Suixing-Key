# 发布：校验 CHANGELOG 条目 → 提交 → 打 tag → 推送远端（网络抖动自动重试）
# 用法：pwsh -File tools\publish.ps1 -VerName 4.9.78 -VerCode 138
param(
    [Parameter(Mandatory = $true)][string]$VerName,
    [string]$VerCode = "",
    [string]$Title = "",
    [int]$Retry = 3
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$git = "C:\Program Files\Git\cmd\git.exe"
if (-not (Test-Path $git)) { $git = (Get-Command git).Source }
Set-Location $repo

function Run($args2, [switch]$AllowFail) {
    $out = & $git -C $repo @args2 2>&1
    if ($LASTEXITCODE -ne 0 -and -not $AllowFail) { throw "git $($args2 -join ' ') 失败：$out" }
    return $out
}

# 1. 版本记录必须存在（CHANGELOG 顶部条目）
$cl = Join-Path $repo 'CHANGELOG.md'
$line = (Select-String -Path $cl -Pattern "^## v$([regex]::Escape($VerName))（" | Select-Object -First 1)
if (-not $line) { throw "CHANGELOG.md 缺少 v$VerName 条目，先在顶部补「## v$VerName（versionCode N，标题）」再发布" }
$heading = $line.Line.TrimStart('#').Trim()
if (-not $Title) {
    # 标题已带版本号时不再重复拼接
    $Title = if ($heading -like "v$VerName*") { $heading.Substring("v$VerName".Length).TrimStart('（', ' ', ':', '：') } else { $heading }
}
$msg = if ($heading -like "v$VerName*") { $heading } else { "v${VerName}: $heading" }

# 2. 交付包必须已归档（命名支持两种：随行_蓝牙数字钥匙_vX.Y.Z.apk / 随行-车型-vX.Y.Z.apk）
$apk = Join-Path $repo "dist\随行_蓝牙数字钥匙_v$VerName.apk"
if (-not (Test-Path $apk)) {
    $alt = Get-ChildItem -Path (Join-Path $repo 'dist') -Filter "*v$VerName.apk" -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($alt) { $apk = $alt.FullName }
}
if (-not (Test-Path $apk)) { throw "缺少交付包：$apk（先跑 gradle -p android :app:assembleRelease 并归档到 dist）" }

# 3. 提交
Run @('add', '-A')
& $git -C $repo diff --cached --quiet
$hasChanges = ($LASTEXITCODE -ne 0)
if ($hasChanges) {
    Run @('commit', '-q', '-m', $msg)
    Write-Output "已提交：v${VerName}: $heading"
} else {
    Write-Output "工作区无改动，跳过提交"
}

# 4. 打 tag（同版本重复发布会覆盖同名 tag）
Run @('tag', '-f', '-a', "v${VerName}", '-m', "v$VerName $Title")

# 5. 推送（主线用普通推送，tag 允许覆盖同版本），失败重试
function Push-WithRetry($args2) {
    for ($i = 1; $i -le $Retry; $i++) {
        $out = & $git -C $repo @args2 2>&1
        if ($LASTEXITCODE -eq 0) { return $true }
        Write-Output "推送失败（第 $i/$Retry 次）：$out"
        if ($i -lt $Retry) { Start-Sleep -Seconds (3 * $i) }
    }
    return $false
}

$okMain = Push-WithRetry @('push', 'origin', 'HEAD:main')
$okTag = Push-WithRetry @('push', '--force', 'origin', "refs/tags/v${VerName}")
if (-not ($okMain -and $okTag)) { throw "推送未完成，本地已提交并打 tag v${VerName}，网络恢复后重试：pwsh -File tools\publish.ps1 -VerName ${VerName}" }

$head = (& $git -C $repo rev-parse --short HEAD).Trim()
Write-Output "已发布：$head  v${VerName}  → origin/main（tag v${VerName}）"
