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
$jdkRoot = Join-Path $env:USERPROFILE '.jdks\ms-21.0.12.1'
if (-not (Test-Path (Join-Path $jdkRoot 'bin\java.exe'))) {
    $candidate = Get-ChildItem (Join-Path $env:USERPROFILE '.jdks') -Directory -ErrorAction SilentlyContinue |
        Where-Object { Test-Path (Join-Path $_.FullName 'bin\java.exe') } |
        Sort-Object Name -Descending | Select-Object -First 1
    if ($candidate) { $jdkRoot = $candidate.FullName }
}
if (-not (Test-Path (Join-Path $jdkRoot 'bin\java.exe'))) {
    throw "A JDK 21 installation is missing: $jdkRoot"
}
$jdkNode.InnerText = $jdkRoot
$config.Save($generated)

if ($PrepareOnly) {
    return
}

# A clean Windows Sandbox has no Debug CRT. The DX12 test binaries are built
# with /MDd, so stage the local (non-redistributable) debug runtime next to
# them. Files land in the gitignored build directory and are not committed.
function Stage-DebugRuntime {
    $target = Join-Path $root 'render-dx12\build\Debug'
    if (-not (Test-Path $target)) {
        throw "DX12 Debug build is missing: $target"
    }
    $vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio\Installer\vswhere.exe'
    if (-not (Test-Path $vswhere)) {
        throw "vswhere.exe is missing: $vswhere"
    }
    $vsInstall = & $vswhere -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
    if (-not $vsInstall) {
        throw 'Visual Studio with C++ tools was not found.'
    }
    $crtDir = Get-ChildItem (Join-Path $vsInstall 'VC\Redist\MSVC\*\debug_nonredist\x64\Microsoft.VC143.DebugCRT') -Directory |
        Sort-Object FullName -Descending | Select-Object -First 1
    if (-not $crtDir) {
        throw 'The Visual C++ debug CRT payload was not found.'
    }
    foreach ($name in @('msvcp140d.dll', 'vcruntime140d.dll', 'vcruntime140_1d.dll')) {
        $destination = Join-Path $target $name
        if (-not (Test-Path $destination)) {
            Copy-Item -LiteralPath (Join-Path $crtDir.FullName $name) -Destination $destination
        }
    }
    $ucrt = Get-ChildItem (Join-Path ${env:ProgramFiles(x86)} 'Windows Kits\10\bin\*\x64\ucrt\ucrtbased.dll') |
        Sort-Object FullName -Descending | Select-Object -First 1
    if (-not $ucrt) {
        throw 'ucrtbased.dll was not found in the Windows SDK.'
    }
    $ucrtDestination = Join-Path $target 'ucrtbased.dll'
    if (-not (Test-Path $ucrtDestination)) {
        Copy-Item -LiteralPath $ucrt.FullName -Destination $ucrtDestination
    }
}
Stage-DebugRuntime

$sandboxExe = Join-Path $env:WINDIR 'System32\WindowsSandbox.exe'
if (-not (Test-Path $sandboxExe)) {
    throw 'Windows Sandbox is not installed. Enable it manually; no Windows components or reboot are changed by this script.'
}
Start-Process -FilePath $sandboxExe -ArgumentList ('"' + $generated + '"')
