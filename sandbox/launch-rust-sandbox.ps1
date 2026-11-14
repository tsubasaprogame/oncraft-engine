param([switch]$PrepareOnly)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$results = Join-Path $PSScriptRoot 'results'
New-Item -ItemType Directory -Force -Path $results | Out-Null

$template = Join-Path $PSScriptRoot 'oncraft-rust-warp.wsb'
$generated = Join-Path $results 'oncraft-rust-warp.current.wsb'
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
$clientDir = Join-Path $root 'render-client-rs\target\release'
$client = Join-Path $clientDir 'oncraft-native.exe'
if (-not (Test-Path $client)) {
    throw "Rust client is not built: $client. Run: cargo build --release -p oncraft-native"
}
# The MSVC runtime is present on the host but not in a clean Windows Sandbox.
# The loader finds it next to the exe; the file is local to target/ and not committed.
$runtime = Join-Path $clientDir 'vcruntime140.dll'
if (-not (Test-Path $runtime)) {
    $systemRuntime = Join-Path $env:WINDIR 'System32\vcruntime140.dll'
    if (-not (Test-Path $systemRuntime)) {
        throw "vcruntime140.dll is missing on the host: $systemRuntime"
    }
    Copy-Item -LiteralPath $systemRuntime -Destination $runtime
}
$sandboxExe = Join-Path $env:WINDIR 'System32\WindowsSandbox.exe'
if (-not (Test-Path $sandboxExe)) {
    throw 'Windows Sandbox is not installed. Enable it manually; no Windows components or reboot are changed by this script.'
}
Start-Process -FilePath $sandboxExe -ArgumentList ('"' + $generated + '"')
