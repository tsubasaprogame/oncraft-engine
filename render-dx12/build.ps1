# OnCraft DX12 — сборка (Этап 1)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path

Write-Host "=== Configure ==="
cmake -S $root -B "$root/build"
if ($LASTEXITCODE -ne 0) { Write-Host "CONFIGURE FAIL: $LASTEXITCODE"; exit $LASTEXITCODE }

Write-Host "=== Build ==="
cmake --build "$root/build" --config Debug
if ($LASTEXITCODE -ne 0) { Write-Host "BUILD FAIL: $LASTEXITCODE"; exit $LASTEXITCODE }

Write-Host "=== OK ==="
exit 0
