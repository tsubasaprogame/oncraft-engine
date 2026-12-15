<#
.SYNOPSIS
    Builds a self-contained distribution of the OnCraft native wgpu client.

.DESCRIPTION
    Steps:
      1. cargo build -p oncraft-native (skipped with -SkipBuild / -DryRun)
      2. resolve render-client-rs/target/<profile>/oncraft-native.exe
      3. copy the exe plus runtime assets discovered from the code:
         - content/assets/audio      (audio.rs default_audio_directory, cwd-relative)
         - config/input-map.json     (input_map.rs DEFAULT_PATH, cwd-relative)
         - render-client-rs/fixtures (model-scene / demo-scene / ui-document samples)
      4. copy LICENSE, NOTICE, docs/THIRD-PARTY.md, docs/ASSET-LICENSES.md
      5. write run.bat and README.md (from packaging/README.template.md)

    Optional bundled runtime (additive, off by default):
      -RuntimeImage <dir> copies a prebuilt jlink image to runtime\ and its
      GPLv2+CE notice summary to licenses\OPENJDK-RUNTIME-NOTICE.txt.
      -BundleRuntime uses packaging\build\runtime-image (build it first with
      gradlew.bat :race-demo:installDist :packaging:buildRuntimeImage).

    Any expected path that is missing fails fast with "missing: <path>".
    -DryRun prints every planned action and changes nothing.
#>
[CmdletBinding()]
param(
    [string]$OutDir = 'dist',
    [switch]$SkipBuild,
    [string]$Profile = 'release',
    [string]$RuntimeImage = '',
    [switch]$BundleRuntime,
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'

$repoRoot = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }
$renderRoot = Join-Path $repoRoot 'render-client-rs'
# Cargo puts the built-in `dev` profile into target/debug; custom profiles use
# their own name as the directory.
$profileDir = switch ($Profile) {
    'dev' { 'debug' }
    default { $Profile }
}
$exeName = 'oncraft-native.exe'
$exePath = Join-Path $renderRoot "target\$profileDir\$exeName"

if (-not [System.IO.Path]::IsPathRooted($OutDir)) {
    $OutDir = Join-Path $repoRoot $OutDir
}
$OutDir = [System.IO.Path]::GetFullPath($OutDir)

if ($BundleRuntime -and -not $RuntimeImage) {
    $RuntimeImage = Join-Path $repoRoot 'packaging\build\runtime-image'
}
if ($RuntimeImage -and -not [System.IO.Path]::IsPathRooted($RuntimeImage)) {
    $RuntimeImage = Join-Path $repoRoot $RuntimeImage
}
if ($RuntimeImage) {
    $RuntimeImage = [System.IO.Path]::GetFullPath($RuntimeImage)
}

function Write-Step { param([string]$Message) Write-Host "== $Message" }
function Write-Missing { param([string]$Path) Write-Host "missing: $Path" -ForegroundColor Red; exit 1 }

# Copy source -> destination; -DryRun only prints the plan.
function Copy-Asset {
    param([string]$Source, [string]$Destination)
    Write-Host ("  copy: {0} -> {1}" -f $Source, $Destination)
    if ($DryRun) { return }
    $destinationParent = Split-Path -Parent $Destination
    if (-not (Test-Path $destinationParent)) {
        New-Item -ItemType Directory -Path $destinationParent -Force | Out-Null
    }
    if (Test-Path $Source -PathType Container) {
        if (Test-Path $Destination -PathType Container) {
            # Copy-Item would nest the source folder inside an existing
            # destination, so copy its children to keep re-runs idempotent.
            Get-ChildItem -LiteralPath $Source -Force | ForEach-Object {
                Copy-Item -LiteralPath $_.FullName -Destination $Destination -Recurse -Force
            }
        }
        else {
            Copy-Item -Path $Source -Destination $Destination -Recurse -Force
        }
    }
    else {
        Copy-Item -Path $Source -Destination $Destination -Force
    }
}

# Fail fast (including in -DryRun) when a required source path is absent.
function Assert-Source { param([string]$Path) if (-not (Test-Path $Path)) { Write-Missing $Path } }

Write-Host "OnCraft native distribution"
Write-Host "  repo:      $repoRoot"
Write-Host "  profile:   $Profile (target dir: $profileDir)"
Write-Host "  out dir:   $OutDir"
Write-Host ("  mode:      {0}" -f $(if ($DryRun) { 'DRY RUN (nothing will change)' } else { 'live' }))
Write-Host ''

# ---------------------------------------------------------------- Step 1: build
Write-Step 'Step 1/5: build oncraft-native'
if ($SkipBuild) {
    Write-Host '  -SkipBuild given: skipping cargo build'
}
elseif ($DryRun) {
    if ($Profile -eq 'release') {
        Write-Host ("  plan:  cargo build -p oncraft-native --release   (in {0})" -f $renderRoot)
    }
    else {
        Write-Host ("  plan:  cargo build -p oncraft-native --profile {0}   (in {1})" -f $Profile, $renderRoot)
    }
}
else {
    $cargoArgs = @('build', '-p', 'oncraft-native')
    if ($Profile -eq 'release') { $cargoArgs += '--release' }
    else { $cargoArgs += @('--profile', $Profile) }
    Write-Host ("  run:   cargo {0}   (in {1})" -f ($cargoArgs -join ' '), $renderRoot)
    Push-Location $renderRoot
    try {
        & cargo @cargoArgs
        if ($LASTEXITCODE -ne 0) {
            Write-Host "error: cargo build failed with exit code $LASTEXITCODE" -ForegroundColor Red
            exit 1
        }
    }
    finally { Pop-Location }
}
Write-Host ''

# --------------------------------------------------------------- Step 2: exe
Write-Step 'Step 2/5: resolve built executable'
if ($DryRun -and -not (Test-Path $exePath)) {
    Write-Host "  exe: $exePath (not built yet; step 1 builds it)"
    Write-Host ("  copy: {0} -> {1}" -f $exePath, (Join-Path $OutDir $exeName))
}
else {
    Assert-Source $exePath
    Write-Host "  exe: $exePath"
    Copy-Asset $exePath (Join-Path $OutDir $exeName)
}
Write-Host ''

# --------------------------------------------------------------- Step 3: assets
Write-Step 'Step 3/5: copy runtime assets'
$assetPlan = @(
    # Audio: audio.rs default_audio_directory() probes content/assets/audio and
    # ../content/assets/audio relative to the working directory; run.bat keeps the
    # client's cwd at its own folder, so the layout mirrors the repo.
    @{ Source = (Join-Path $repoRoot 'content\assets\audio'); Destination = (Join-Path $OutDir 'content\assets\audio') }
    # Input map: input_map.rs DEFAULT_PATH = config/input-map.json (cwd-relative).
    @{ Source = (Join-Path $repoRoot 'config\input-map.json'); Destination = (Join-Path $OutDir 'config\input-map.json') }
    # Bridge-free model scenes (glTF/GLB + JSON), sample demo snapshot and UI
    # documents for --model-scene / --demo --scene / --ui-document. The client has
    # no default OCPK path (render-assets is caller-driven), so fixtures are the
    # ready-made inputs users can point the flags at.
    @{ Source = (Join-Path $renderRoot 'fixtures\model-scene'); Destination = (Join-Path $OutDir 'examples\model-scene') }
    @{ Source = (Join-Path $renderRoot 'fixtures\demo-scene-v1.json'); Destination = (Join-Path $OutDir 'examples\demo-scene-v1.json') }
    @{ Source = (Join-Path $renderRoot 'fixtures\ui'); Destination = (Join-Path $OutDir 'examples\ui') }
)
foreach ($item in $assetPlan) {
    Assert-Source $item.Source
    Copy-Asset $item.Source $item.Destination
}
Write-Host ''

# -------------------------------------------------------------- Step 4: licenses
Write-Step 'Step 4/5: copy license documents'
$licensePlan = @(
    @{ Source = (Join-Path $repoRoot 'LICENSE'); Destination = (Join-Path $OutDir 'licenses\LICENSE') }
    @{ Source = (Join-Path $repoRoot 'NOTICE'); Destination = (Join-Path $OutDir 'licenses\NOTICE') }
    @{ Source = (Join-Path $repoRoot 'docs\THIRD-PARTY.md'); Destination = (Join-Path $OutDir 'licenses\THIRD-PARTY.md') }
    @{ Source = (Join-Path $repoRoot 'docs\ASSET-LICENSES.md'); Destination = (Join-Path $OutDir 'licenses\ASSET-LICENSES.md') }
)
foreach ($item in $licensePlan) {
    Assert-Source $item.Source
    Copy-Asset $item.Source $item.Destination
}
Write-Host ''

# ------------------------------------------------------------- Step 5: launchers
Write-Step 'Step 5/5: write run.bat and README.md'
$runBatPath = Join-Path $OutDir 'run.bat'
$runBatContent = @"
@echo off
rem Launches the OnCraft native client from its own directory.
pushd "%~dp0"
oncraft-native.exe %*
set "ONCRAFT_EXIT=%ERRORLEVEL%"
popd
exit /b %ONCRAFT_EXIT%
"@

$version = 'dev'
if (Get-Command git -ErrorAction SilentlyContinue) {
    try {
        $describe = & git -C $repoRoot describe --tags --always --dirty 2>$null
        if ($LASTEXITCODE -eq 0 -and $describe) { $version = $describe.Trim() }
    }
    catch { $version = 'dev' }
}
Write-Host "  version: $version"

$templatePath = Join-Path $repoRoot 'packaging\README.template.md'
Assert-Source $templatePath
if ($DryRun) {
    Write-Host ("  write: {0} (from {1}, version {2})" -f $runBatPath, $templatePath, $version)
    Write-Host ("  write: {0} (from {1}, version {2})" -f (Join-Path $OutDir 'README.md'), $templatePath, $version)
}
else {
    $runBatParent = Split-Path -Parent $runBatPath
    if (-not (Test-Path $runBatParent)) { New-Item -ItemType Directory -Path $runBatParent -Force | Out-Null }
    Set-Content -Path $runBatPath -Value $runBatContent -Encoding ASCII
    $template = Get-Content -Path $templatePath -Raw
    $readme = $template.Replace('{{VERSION}}', $version)
    Set-Content -Path (Join-Path $OutDir 'README.md') -Value $readme -Encoding UTF8
    Write-Host "  wrote: $runBatPath"
    Write-Host ("  wrote: {0}" -f (Join-Path $OutDir 'README.md'))
}
if ($RuntimeImage) {
    Write-Host ''
    Write-Step 'Optional: bundle Java runtime'
    $runtimeNotice = Join-Path $repoRoot 'packaging\src\main\resources\org\oncraft\packaging\OPENJDK-RUNTIME-NOTICE.txt'
    if ($DryRun -and -not (Test-Path $RuntimeImage)) {
        Write-Host "  runtime image: $RuntimeImage (not built yet; run gradlew.bat :race-demo:installDist :packaging:buildRuntimeImage)"
        Write-Host ("  copy: {0} -> {1}" -f $RuntimeImage, (Join-Path $OutDir 'runtime'))
        Write-Host ("  copy: {0} -> {1}" -f $runtimeNotice, (Join-Path $OutDir 'licenses\OPENJDK-RUNTIME-NOTICE.txt'))
    }
    else {
        Assert-Source $RuntimeImage
        Assert-Source (Join-Path $RuntimeImage 'bin\java.exe')
        Assert-Source (Join-Path $RuntimeImage 'legal\java.base\LICENSE')
        Copy-Asset $RuntimeImage (Join-Path $OutDir 'runtime')
        Assert-Source $runtimeNotice
        Copy-Asset $runtimeNotice (Join-Path $OutDir 'licenses\OPENJDK-RUNTIME-NOTICE.txt')
    }
}
Write-Host ''
Write-Host $(if ($DryRun) { 'Dry run complete: no files were changed.' } else { "Distribution ready in: $OutDir" })