param(
    [Parameter(Mandatory = $true)]
    [string]$Target
)

$ErrorActionPreference = "Stop"
$overlayRoot = Join-Path $PSScriptRoot "..\fcitx5-overlay" | Resolve-Path

if (-not (Test-Path (Join-Path $Target "settings.gradle.kts"))) {
    throw "Target does not look like fcitx5-android: $Target"
}

Get-ChildItem $overlayRoot -Recurse -File | ForEach-Object {
    $rel = $_.FullName.Substring($overlayRoot.Path.Length).TrimStart("\", "/")
    $dest = Join-Path $Target $rel
    New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null
    Copy-Item $_.FullName $dest -Force
    Write-Host "applied $rel"
}

Write-Host "Done. Overlay applied to $Target"
