# 随行 · SDD 自检脚本（对应 .sdd.yaml 的 checks 段）
# 用法：pwsh -File tools\sdd-check.ps1
# 退出码：0 全绿；1 有 FAIL
# 说明：存量债务走 ratchet（tools\sdd-baseline.json），只允许变少，不允许新增。
param([switch]$Quiet, [switch]$UpdateBaseline)

$ErrorActionPreference = 'Stop'
$ROOT = Split-Path -Parent $PSScriptRoot
$HTML = Join-Path $ROOT 'web\index.html'
$CL   = Join-Path $ROOT 'CHANGELOG.md'
$DIST = Join-Path $ROOT 'dist'
$JAVA = Join-Path $ROOT 'android\app\src\main\java'
$BASE = Join-Path $PSScriptRoot 'sdd-baseline.json'

$baseline = if (Test-Path $BASE) { Get-Content $BASE -Raw | ConvertFrom-Json } else { [pscustomobject]@{ long_lines = 0; inline_styles = 0 } }
$fail = 0
function Ok([string]$name, [string]$detail = '') {
    Write-Host ("  PASS  {0}{1}" -f $name, $(if ($detail) { "  $detail" } else { '' })) -ForegroundColor Green
}
function Bad([string]$name, [string]$detail = '') {
    $script:fail++
    Write-Host ("  FAIL  {0}{1}" -f $name, $(if ($detail) { "  $detail" } else { '' })) -ForegroundColor Red
}
function Section([string]$t) { if (-not $Quiet) { Write-Host "`n[$t]" -ForegroundColor Cyan } }

$text = [System.IO.File]::ReadAllText($HTML)

Section 'UI 令牌'
$badRadius = [regex]::Matches($text, 'border-radius:\s*(\d+)px') | Where-Object {
    [int]$_.Groups[1].Value -ge 6 -and $_.Groups[1].Value -ne '999'
}
if ($badRadius.Count -eq 0) { Ok '圆角只用令牌' } else {
    Bad '圆角只用令牌' ("$($badRadius.Count) 处 -> " + (($badRadius | ForEach-Object { $_.Value } | Select-Object -Unique -First 6) -join ', '))
}

$badBorder = @(Select-String -Path $HTML -Pattern 'border:\s*1px solid' | Where-Object { $_.Line -notmatch 'transparent' })
$badBorderCount = $badBorder.Count
if ($badBorderCount -eq 0) { Ok '描边统一 .5px' } else { Bad '描边统一 .5px' "$badBorderCount 处 1px solid" }

$inline = [regex]::Matches($text, 'style="').Count
if ($inline -le [int]$baseline.inline_styles) { Ok '内联样式不增加' "当前 $inline（上限 $($baseline.inline_styles)）" }
else { Bad '内联样式不增加' "当前 $inline > 基线 $($baseline.inline_styles)" }

if ($text -match '\.vital-cards') { Ok '速览单卡结构' } else { Bad '速览单卡结构' '缺少 .vital-cards 容器' }

Section '版本与记录'
$clText = if (Test-Path $CL) { [System.IO.File]::ReadAllText($CL) } else { '' }
$topLine = ($clText -split "`r?`n" | Where-Object { $_ -match '^##\s' } | Select-Object -First 1)
$pat = '^## v(\d+\.\d+\.\d+)（versionCode (\d+)，(.+)）$'
$topVer = $null
if ($topLine -and $topLine -match $pat) {
    $topVer = $Matches[1]; $code = $Matches[2]
    Ok 'CHANGELOG 顶部格式' "v$topVer / vc$code"
    $apk = Get-ChildItem $DIST -Filter "*v$topVer.apk" -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($apk) { Ok 'APK 已归档' "$($apk.Name)  $($apk.Length) 字节" }
    else { Bad 'APK 已归档' "dist 下没有 *v$topVer.apk" }
} else {
    Bad 'CHANGELOG 顶部格式' $(if ($topLine) { "实际: $topLine" } else { 'CHANGELOG 为空或无 ## 标题' })
}

Section '代码规范'
$long = @()
Get-ChildItem $JAVA -Recurse -Filter *.java | ForEach-Object {
    $f = $_
    $n = 0
    foreach ($line in [System.IO.File]::ReadLines($f.FullName)) {
        $n++
        if ($line.Length -gt 140) { $long += "$($f.Name):$n($($line.Length))" }
    }
}
if ($long.Count -le [int]$baseline.long_lines) {
    Ok 'Java 单行 ≤140（存量棘轮）' "当前 $($long.Count) 行超长，基线 $($baseline.long_lines)"
} else {
    Bad 'Java 单行 ≤140' ("新增超长行，当前 $($long.Count) > 基线 $($baseline.long_lines)： " + (($long | Select-Object -First 5) -join '; '))
}

$todo = @(Get-ChildItem $JAVA -Recurse -Filter *.java | Select-String -Pattern 'TODO|FIXME' -CaseSensitive)
if ($todo.Count -eq 0) { Ok '无 TODO/FIXME 残留' } else { Bad '无 TODO/FIXME 残留' "$($todo.Count) 处" }

$leak = @()
foreach ($p in @('local\keys\appkeys.json', 'local\signing\carctrl.jks')) {
    if (Test-Path (Join-Path $ROOT $p)) {
        git -C $ROOT ls-files --error-unmatch $p 2>$null | Out-Null
        if ($LASTEXITCODE -eq 0) { $leak += $p }
    }
}
if ($leak.Count -eq 0) { Ok '密钥/签名未入库' } else { Bad '密钥/签名未入库' ($leak -join ', ') }

if ($UpdateBaseline) {
    [pscustomobject]@{ long_lines = $long.Count; inline_styles = $inline } | ConvertTo-Json | Set-Content $BASE -Encoding utf8
    Write-Host "`n已写入基线：$BASE" -ForegroundColor Yellow
}

Write-Host ''
if ($fail -eq 0) { Write-Host 'SDD 自检：全部通过' -ForegroundColor Green; exit 0 }
else { Write-Host "SDD 自检：$fail 项未通过" -ForegroundColor Red; exit 1 }
