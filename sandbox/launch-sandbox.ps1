param([switch]$PrepareOnly)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$results = Join-Path $PSScriptRoot 'results'
New-Item -ItemType Directory -Force -Path $results | Out-Null

$template = Join-Path $PSScriptRoot 'oncraft-warp.wsb'
$generated = Join-Path $results 'oncraft-warp.current.wsb'
[xml]$config = Get-Content -Raw -LiteralPath $template
$sourceNode = $config.SelectSingleNode("/Configuration/MappedFolders/MappedFolder[SandboxFolder='C:\oncraft-src']/HostFolder")
$resultsNode = $config.SelectSingleNode("/Configuration/MappedFolders/MappedFolder[SandboxFolder='C:\oncraft-results']/HostFolder")
if ($null -eq $sourceNode -or $null -eq $resultsNode) {
    throw 'Sandbox source/results mappings are missing.'
}
$sourceNode.InnerText = $root
$resultsNode.InnerText = $results
$config.Save($generated)

if ($PrepareOnly) {
    return
}
$sandboxExe = Join-Path $env:WINDIR 'System32\WindowsSandbox.exe'
if (-not (Test-Path $sandboxExe)) {
    throw 'Windows Sandbox is not installed. Enable it manually; no Windows components or reboot are changed by this script.'
}
Start-Process -FilePath $sandboxExe -ArgumentList ('"' + $generated + '"')
