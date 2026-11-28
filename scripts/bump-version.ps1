# 升级版本号，并自动生成该版本的说明文档模板。
#
# 用法（在项目根目录打开 PowerShell 或 Android Studio 的 Terminal）：
#   scripts\bump-version.bat          小版本 +1，例如 0.0.1 -> 0.0.2（默认）
#   scripts\bump-version.bat minor    中版本 +1，例如 0.0.9 -> 0.1.0
#   scripts\bump-version.bat major    大版本 +1，例如 0.4.0 -> 1.0.0
#
# 它会做三件事：
#   1. 修改 version.properties（版本号 + versionCode 加 1）
#   2. 从 docs/releases/_TEMPLATE.md 复制出 docs/releases/v新版本.md
#   3. 在 CHANGELOG.md 顶部插入新版本条目

param(
    [ValidateSet("patch", "minor", "major")]
    [string]$Part = "patch"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$utf8 = New-Object System.Text.UTF8Encoding $false   # 无 BOM，避免 Gradle 读错

function Read-Text($path) { [System.IO.File]::ReadAllText($path, $utf8) }
function Write-Text($path, $text) { [System.IO.File]::WriteAllText($path, $text, $utf8) }

# ---- 1. 版本号 ----
$propsPath = Join-Path $root "version.properties"
$props = @{}
foreach ($line in (Read-Text $propsPath) -split "`r?`n") {
    if ($line -match '^\s*([A-Z_]+)\s*=\s*(.+?)\s*$') { $props[$Matches[1]] = $Matches[2] }
}
$oldName = $props["VERSION_NAME"]
$oldCode = [int]$props["VERSION_CODE"]
$v = $oldName.Split(".") | ForEach-Object { [int]$_ }
switch ($Part) {
    "major" { $v[0]++; $v[1] = 0; $v[2] = 0 }
    "minor" { $v[1]++; $v[2] = 0 }
    "patch" { $v[2]++ }
}
$newName = "$($v[0]).$($v[1]).$($v[2])"
$newCode = $oldCode + 1
Write-Text $propsPath "VERSION_NAME=$newName`nVERSION_CODE=$newCode`n"

# ---- 2. 版本说明文档 ----
$today = Get-Date -Format "yyyy-MM-dd"
$docPath = Join-Path $root "docs\releases\v$newName.md"
if (-not (Test-Path $docPath)) {
    $tpl = Read-Text (Join-Path $root "docs\releases\_TEMPLATE.md")
    $tpl = $tpl.Replace("{{VERSION}}", $newName).Replace("{{CODE}}", "$newCode").Replace("{{DATE}}", $today)
    Write-Text $docPath $tpl
}

# ---- 3. CHANGELOG ----
$changelogPath = Join-Path $root "CHANGELOG.md"
$marker = "<!-- 新版本插入到这一行下面 -->"
$entry = "$marker`n`n## [$newName] - $today`n`n详见 [docs/releases/v$newName.md](docs/releases/v$newName.md)`n"
$changelog = Read-Text $changelogPath
if ($changelog.Contains($marker)) {
    Write-Text $changelogPath ($changelog.Replace($marker, $entry))
}

Write-Host ""
Write-Host "版本已升级：$oldName (code $oldCode)  ->  $newName (code $newCode)" -ForegroundColor Green
Write-Host "请编辑：docs\releases\v$newName.md（填写新功能、修复的问题）"
Write-Host "然后在 Gradle 面板运行 exportReleaseApk，得到 release\jianyin-v$newName.apk"
