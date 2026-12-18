param(
    [string]$Target = "",
    [string]$AbiFilters = "arm64-v8a",
    [string]$JavaHome = "C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot"
)

$ErrorActionPreference = "Stop"

$repoRoot = Join-Path $PSScriptRoot ".." | Resolve-Path
if (-not $Target) {
    $Target = Join-Path $repoRoot "fcitx5-t9"
}

if (-not (Test-Path (Join-Path $Target "settings.gradle.kts"))) {
    throw "Build tree not found: $Target  (expected fcitx5-android with settings.gradle.kts)"
}

$apply = Join-Path $PSScriptRoot "apply-overlay.ps1"
& $apply -Target $Target

# Prefer density PNG launcher foregrounds over upstream vector XML.
$drawable = Join-Path $Target "app\src\main\res\drawable"
@(
    "ic_launcher_foreground.xml",
    "ic_launcher_foreground_debug.xml",
    "ic_launcher_foreground_monochrome.xml",
    "ic_launcher_foreground_monochrome_debug.xml"
) | ForEach-Object {
    $p = Join-Path $drawable $_
    if (Test-Path $p) { Remove-Item $p -Force }
}

$env:JAVA_HOME = $JavaHome

# CMake FindGettext needs msgfmt/msgmerge on PATH (portable copy under tools/).
$gettextEnv = Join-Path $repoRoot "tools\gettext-env.ps1"
if (Test-Path $gettextEnv) {
    . $gettextEnv
} elseif (Test-Path (Join-Path $repoRoot "tools\gettext\bin\msgfmt.exe")) {
    $bin = Join-Path $repoRoot "tools\gettext\bin"
    $env:Path = "$bin;$env:Path"
}

Push-Location $Target
try {
    & .\gradlew.bat ":app:assembleDebug" "-PabiFilters=$AbiFilters"
    if ($LASTEXITCODE -ne 0) { throw "gradle assembleDebug failed: $LASTEXITCODE" }

    $apk = Get-ChildItem ".\app\build\outputs\apk\debug\*.apk" | Select-Object -First 1
    if (-not $apk) { throw "APK not found under app/build/outputs/apk/debug" }

    $releaseDir = Join-Path $repoRoot "release"
    New-Item -ItemType Directory -Force -Path $releaseDir | Out-Null
    $dest = Join-Path $releaseDir "jianyue-app-arm64-debug.apk"
    Write-Host "APK: $($apk.FullName)"
    try {
        Copy-Item $apk.FullName $dest -Force -ErrorAction Stop
        Write-Host "Copied to: $dest"
    } catch {
        Write-Warning "Could not copy to release/ (file may be locked): $($_.Exception.Message)"
        Write-Host "Install from build output instead: $($apk.FullName)"
    }
}
finally {
    Pop-Location
}
