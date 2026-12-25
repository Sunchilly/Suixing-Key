# 存档当前工作区（相当于 git commit + tag），失败不改动任何文件
# 用法：pwsh -File tools\checkpoint.ps1 -Message "完成长效连接改造"
param(
    [Parameter(Mandatory = $true)][string]$Message,
    [string]$Tag = ""
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$git = "C:\Program Files\Git\cmd\git.exe"
if (-not (Test-Path $git)) { $git = (Get-Command git).Source }

& $git -C $repo add -A
& $git -C $repo commit -q -m $Message
if ($Tag) { & $git -C $repo tag -f $Tag }
$head = (& $git -C $repo rev-parse --short HEAD).Trim()
Write-Output "已存档：$head  $Message"
if ($Tag) { Write-Output "标签：$Tag（回退用：pwsh -File tools\rollback.ps1 -Ref $Tag）" }