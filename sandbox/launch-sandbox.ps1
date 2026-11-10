$ErrorActionPreference = 'Stop'
$sandboxExe = Join-Path $env:WINDIR 'System32\WindowsSandbox.exe'
if (-not (Test-Path $sandboxExe)) {
    throw 'Windows Sandbox is not installed. Enable it manually; no Windows components or reboot are changed by this script.'
}
$root = Split-Path -Parent $PSScriptRoot
New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot 'results') | Out-Null
Start-Process -FilePath $sandboxExe -ArgumentList ('"' + (Join-Path $PSScriptRoot 'oncraft-warp.wsb') + '"')
