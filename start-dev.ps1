# 一键启动本机开发环境：后端(8080) + 前端 H5(5173)。
# 配置自动从根目录 .env 读取（.env 已被 .gitignore 忽略，不会泄漏）。
# 用法：在项目根目录执行 .\start-dev.ps1
#
# 注意：本机直接跑不会像 docker-compose 那样自动读 .env，所以才有这个脚本。
# .env 里的 DB_PASSWORD 会被映射为后端需要的 PERSONAL_HUB_DB_PASSWORD。

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$envFile = Join-Path $root '.env'

if (-not (Test-Path $envFile)) {
    Write-Host "未找到 .env 文件：$envFile" -ForegroundColor Red
    Write-Host "请先复制 .env.example 为 .env 并填写真实密码。" -ForegroundColor Yellow
    exit 1
}

Get-Content $envFile | ForEach-Object {
    $line = $_.Trim()
    if ($line -eq '' -or $line.StartsWith('#')) { return }
    if ($line -match '^([^#=]+)=(.*)$') {
        $name = $Matches[1].Trim()
        $value = $Matches[2].Trim()
        if ($name -eq 'DB_PASSWORD') { $name = 'PERSONAL_HUB_DB_PASSWORD' }
        [Environment]::SetEnvironmentVariable($name, $value, 'Process')
    }
}

if (-not $env:PERSONAL_HUB_ADMIN_PASSWORD -or $env:PERSONAL_HUB_ADMIN_PASSWORD.Length -lt 8) {
    Write-Host ".env 里 PERSONAL_HUB_ADMIN_PASSWORD 为空或不足 8 位，后端将不会创建/更新管理员。" -ForegroundColor Yellow
}

Write-Host "启动后端 (8080)…" -ForegroundColor Green
Start-Process powershell -ArgumentList '-NoExit', '-Command', @"
Set-Location '$root\backend'
[Environment]::SetEnvironmentVariable('PERSONAL_HUB_DB_PASSWORD', '$env:PERSONAL_HUB_DB_PASSWORD', 'Process')
[Environment]::SetEnvironmentVariable('PERSONAL_HUB_ADMIN_USERNAME', '$env:PERSONAL_HUB_ADMIN_USERNAME', 'Process')
[Environment]::SetEnvironmentVariable('PERSONAL_HUB_ADMIN_PASSWORD', '$env:PERSONAL_HUB_ADMIN_PASSWORD', 'Process')
mvn spring-boot:run
"@

Write-Host "启动前端 H5 (5173)…" -ForegroundColor Green
Start-Process powershell -ArgumentList '-NoExit', '-Command', "Set-Location '$root\frontend'; npm run dev:h5"

Write-Host ""
Write-Host "两个窗口已打开。等后端出现 'Started BackendApplication' 后：" -ForegroundColor Cyan
Write-Host "  浏览器访问 http://localhost:5173"
Write-Host "  账号密码 = .env 里的 PERSONAL_HUB_ADMIN_USERNAME / PERSONAL_HUB_ADMIN_PASSWORD"
