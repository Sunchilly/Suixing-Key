# 回退到某个存档（tag / 提交号 / 分支），会丢弃当前未提交改动
# 用法：pwsh -File tools\rollback.ps1 -Ref pre-fix-4.9.18
#       pwsh -File tools\rollback.ps1 -Ref pre-fix-4.9.18 -KeepBranch   # 新建分支保留现在的改动
param(
    [Parameter(Mandatory = $true)][string]$Ref,
    [switch]$KeepBranch
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent $PSScriptRoot
$git = "C:\Program Files\Git\cmd\git.exe"
if (-not (Test-Path $git)) { $git = (Get-Command git).Source }

# 回退前先给当前状态留一个保险存档，避免误操作丢代码
& $git -C $repo add -A
& $git -C $repo commit -q -m "wip: 回退前的自动保险存档" 2>$null
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
& $git -C $repo tag -f "auto-backup-$stamp" | Out-Null

if ($KeepBranch) {
    & $git -C $repo checkout -b "from-$Ref-$stamp" $Ref
    Write-Output "已在新分支 from-$Ref-$stamp 上，原状态保留在 main"
} else {
    & $git -C $repo reset --hard $Ref
    Write-Output "已回退到 $Ref（回退前的状态已打标签 auto-backup-$stamp）"
}
& $git -C $repo log --oneline -3