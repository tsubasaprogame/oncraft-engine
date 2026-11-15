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
$pythonNode = $config.SelectSingleNode("/Configuration/MappedFolders/MappedFolder[SandboxFolder='C:\python313']/HostFolder")
$jdkNode = $config.SelectSingleNode("/Configuration/MappedFolders/MappedFolder[SandboxFolder='C:\jdk21']/HostFolder")
if ($null -eq $sourceNode -or $null -eq $resultsNode -or $null -eq $pythonNode -or $null -eq $jdkNode) {
    throw 'Sandbox source/results/python/jdk mappings are missing.'
}
$sourceNode.InnerText = $root
$resultsNode.InnerText = $results
$pythonRoot = Join-Path $env:LOCALAPPDATA 'Programs\Python\Python313'
if (-not (Test-Path $pythonRoot)) {
    throw "Python 3.13 is missing: $pythonRoot"
}
$pythonNode.InnerText = $pythonRoot
$jdkRoot = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { 'C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot' }
if (-not (Test-Path (Join-Path $jdkRoot 'bin\java.exe'))) {
    throw "JDK 21 is missing: $jdkRoot"
}
$jdkNode.InnerText = $jdkRoot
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
# Fresh cross-backend visual reference: the same Rust client on the host GPU
# (OpenGL) is captured before the sandbox starts. The sandbox compares its
# DX12/WARP capture against this file, so the reference is not a stale image.
$python = Join-Path $env:LOCALAPPDATA 'Programs\Python\Python313\python.exe'
$reference = Join-Path $results 'reference-gl-demo.png'
& $python (Join-Path $root 'render-client-rs\tests\capture_native.py') `
    --client rust --backend gl --scene demo --output $reference `
    --width 1600 --height 900
if ($LASTEXITCODE -ne 0) {
    throw "Host OpenGL reference capture failed: $LASTEXITCODE"
}
$sandboxExe = Join-Path $env:WINDIR 'System32\WindowsSandbox.exe'
if (-not (Test-Path $sandboxExe)) {
    throw 'Windows Sandbox is not installed. Enable it manually; no Windows components or reboot are changed by this script.'
}
Start-Process -FilePath $sandboxExe -ArgumentList ('"' + $generated + '"')
