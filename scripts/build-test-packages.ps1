# Сборка тестовых пакетов Нова (Windows).
#
# Готовит сразу три вещи в папку dist:
#   * Nova-<версия>-win-x64.zip — портативная версия: распаковал и запустил, без установщика;
#   * Nova-<версия>.msi       — обычный установщик с русским мастером;
#   * Nova-watch-debug.apk    — приложение для часов (собирается и на Windows: это Android-пакет).
#
# Почему отдельный скрипт: jpackage собирает пакет только под ту систему, на которой запущен.
# На macOS/Windows-пакет не собрать, поэтому Windows-пакеты делает этот скрипт на Windows.
#
# Запуск из корня репозитория:  powershell -ExecutionPolicy Bypass -File scripts/build-test-packages.ps1

param(
    [string]$Version = "",
    [switch]$SkipMsi
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$dist = Join-Path $root "dist"
New-Item -ItemType Directory -Force -Path $dist | Out-Null

Push-Location $root
try {
    $gradle = if (Test-Path ".\gradlew.bat") { ".\gradlew.bat" } else { "gradle" }
    $versionArgs = @()
    if ($Version -ne "") { $versionArgs = @("-Pnova.desktopVersion=$Version") }

    Write-Host "== Часы: APK для тестов" -ForegroundColor Cyan
    & $gradle --no-daemon :wear:assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Сборка APK для часов не удалась" }
    Copy-Item "wear\build\outputs\apk\debug\wear-debug.apk" (Join-Path $dist "Nova-watch-debug.apk") -Force

    Write-Host "== Компьютер: портативная сборка" -ForegroundColor Cyan
    & $gradle --no-daemon :desktop:portableZip @versionArgs
    if ($LASTEXITCODE -ne 0) { throw "Сборка портативной версии не удалась" }

    if (-not $SkipMsi) {
        Write-Host "== Компьютер: установщик MSI" -ForegroundColor Cyan
        & $gradle --no-daemon :desktop:packageMsiRu @versionArgs
        if ($LASTEXITCODE -ne 0) { throw "Сборка MSI не удалась" }
        Get-ChildItem "desktop\build\compose\binaries\main\msi\*.msi" -ErrorAction SilentlyContinue |
            ForEach-Object { Copy-Item $_.FullName (Join-Path $dist $_.Name) -Force }
    }

    Write-Host "`nГотово. Пакеты в папке dist:" -ForegroundColor Green
    Get-ChildItem $dist | Select-Object Name, @{ N = "МБ"; E = { [math]::Round($_.Length / 1MB, 1) } } | Format-Table
} finally {
    Pop-Location
}
