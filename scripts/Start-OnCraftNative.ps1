[CmdletBinding()]
param(
    [switch]$SmokeTest,
    [switch]$BridgeOnly,
    [switch]$ClientOnly,
    [switch]$Race,
    [switch]$Skinned,
    [switch]$NetRender,
    [switch]$Fps,
    [switch]$Rpg,
    [switch]$IronYard,
    [switch]$Destruction,
    [switch]$Template,
    [string]$Preset = '',
    # Optional local truck model assets for -Race (native `--model` ids) and
    # an optional local-only wheel placement manifest (host-side only).
    # Value-bearing paths are also carried to the host through
    # ORG_GRADLE_PROJECT_raceModel* environment variables so spaces survive.
    [string]$TruckBody = '',
    [string]$TruckWheel = '',
    [string]$TruckWheelFront = '',
    [string]$TruckWheelRear = '',
    [string]$TruckWheelFrontRight = '',
    [string]$TruckWheelRearRight = '',
    [string]$TruckManifest = '',
    # Optional oncraft.race-car v1 spec: fills unset body/wheel/manifest slots
    # from its package directory; livery and health pick the body stage.
    [string]$TruckCar = '',
    [string]$TruckLivery = '',
    [string]$TruckHealth = '',
    # Optional local world environment for -Race (native --model world=... plus
    # host-side manifest/placement). Paths travel through ORG_GRADLE_PROJECT_raceWorld*.
    [string]$WorldModel = '',
    [string]$WorldManifest = '',
    [string]$WorldPosition = '',
    [string]$WorldYaw = '',
    [string]$WorldScale = '',
    # Optional local `oncraft.race-track` v1 package (track.json + heightmap +
    # sibling world.glb) for -Race. Its sibling world.glb is registered as the
    # native `world` model when -WorldModel/-WorldManifest are omitted.
    [string]$Track = '',
    [int]$Port = 4747,
    [ValidateSet('auto', 'dx12', 'vulkan', 'gl')]
    [string]$Backend = 'auto',
    [ValidateSet('', 'auto', 'warp')]
    [string]$Adapter = '',
    [switch]$NoAudio,
    [switch]$NoVsync,
    [switch]$DebugUi,
    # Optional native sky pass override for window frames (`--sky`).
    [ValidateSet('', 'atmosphere', 'space')]
    [string]$Sky = '',
    [switch]$Prediction,
    # Ranges mirror NetRenderCli validation: prediction delay 0..120 ticks,
    # remote interpolation delay 0..1000 ticks.
    [ValidateRange(0, 120)]
    [int]$PredictionDelayTicks = 0,
    [ValidateRange(0, 1000)]
    [int]$InterpolationDelayTicks = 0,
    # Net-render discovery / TLS / auth (solo host only, opt-in). Value-bearing
    # options are carried downstream through ORG_GRADLE_PROJECT_* environment
    # variables, because keystore paths and passwords can contain spaces that
    # the cmd /s /c argument chain would otherwise split.
    [switch]$Announce,
    [string]$RoomName = '',
    [switch]$Tls,
    [string]$TlsKeystore = '',
    [string]$TlsPassword = '',
    [string]$TlsTruststore = '',
    [string]$TlsTrustPassword = '',
    [switch]$TlsClientAuth,
    [string]$TlsServerName = '',
    [string]$AuthToken = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

# Windows PowerShell 5.1 otherwise encodes redirected UTF-8 output page by page.
try {
    [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
    $OutputEncoding = New-Object System.Text.UTF8Encoding($false)
} catch {
    # Non-console hosts do not expose OutputEncoding; nothing to fix there.
}

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$gradle = Join-Path $root 'gradlew.bat'
$manifest = Join-Path $root 'render-client-rs\Cargo.toml'
$exe = Join-Path $root 'render-client-rs\target\release\oncraft-native.exe'
$audioDir = Join-Path $root 'content\assets\audio'

# -Skinned is a race-demo mode; make it imply -Race so the property always has
# a host that publishes skinned entities.
if ($Skinned) {
    $Race = $true
}

# -NetRender owns its own solo host/render process; it is not the race input mode.
if ($NetRender) {
    $Race = $false
    $Skinned = $false
}

# -Destruction owns its own static assembly host; it has no input mode.
if ($Destruction) {
    $Race = $false
    $Skinned = $false
    $NetRender = $false
    $Template = $false
}

# -Template owns its own deterministic ECS host; it has no input mode either.
if ($Template) {
    $Race = $false
    $Skinned = $false
    $NetRender = $false
    $Destruction = $false
}

# -Fps owns its own Jolt arena host; it is a window-only input mode.
if ($Fps) {
    $Race = $false
    $Skinned = $false
    $NetRender = $false
    $Destruction = $false
    $Template = $false
    $Rpg = $false
}

# -Rpg owns its own Jolt valley host; it is a window-only input mode.
if ($Rpg) {
    $Race = $false
    $Skinned = $false
    $NetRender = $false
    $Destruction = $false
    $Template = $false
    $Fps = $false
}

# -IronYard owns its own Derby Six host; it is a window-only input mode.
if ($IronYard) {
    $Race = $false
    $Skinned = $false
    $NetRender = $false
    $Destruction = $false
    $Template = $false
    $Fps = $false
    $Rpg = $false
}

# Each host mode swaps only the host application; the native client, transport and logs stay shared.
$hostProject = if ($NetRender) {
    ':net-render-demo:runSolo'
}
elseif ($Race) {
    ':race-demo:run'
}
elseif ($Destruction) {
    ':destruction-demo:run'
}
elseif ($Template) {
    ':template-demo:run'
}
elseif ($Fps) {
    ':fps-demo:run'
}
elseif ($Rpg) {
    ':rpg-demo:run'
}
elseif ($IronYard) {
    ':iron-yard-demo:run'
}
else {
    ':render-bridge:run'
}
$hostBuildProject = if ($NetRender) {
    ':net-render-demo:classes'
}
elseif ($Race) {
    ':race-demo:classes'
}
elseif ($Destruction) {
    ':destruction-demo:classes'
}
elseif ($Template) {
    ':template-demo:classes'
}
elseif ($Fps) {
    ':fps-demo:classes'
}
elseif ($Rpg) {
    ':rpg-demo:classes'
}
elseif ($IronYard) {
    ':iron-yard-demo:classes'
}
else {
    ':render-bridge:classes'
}
$hostLabel = if ($NetRender) { 'Net render demo' } elseif ($Race) { 'Race demo' } elseif ($Destruction) { 'Destruction demo' } elseif ($Template) { 'Template demo' } elseif ($Fps) { 'FPS demo' } elseif ($Rpg) { 'RPG demo' } elseif ($IronYard) { 'IRON YARD demo' } else { 'Render bridge' }

# Native `--model <id>=<path>` specs for the optional imported truck models.
$raceModelSpecs = @()
$raceCarSpecPath = ''
if ($Race) {
    # `-TruckCar <race-car.json>` resolves unset body/wheel/manifest slots from
    # the oncraft.race-car v1 package so the native client receives matching
    # --model paths. Explicit -TruckBody/-TruckWheel/-TruckManifest still win.
    if (-not [string]::IsNullOrWhiteSpace($TruckCar)) {
        $raceCarSpecPath = if ([System.IO.Path]::IsPathRooted($TruckCar)) {
            $TruckCar
        }
        else {
            Join-Path $root $TruckCar
        }
        if (-not (Test-Path -LiteralPath $raceCarSpecPath -PathType Leaf)) {
            throw "Race car spec not found: $raceCarSpecPath"
        }
        $carSpecDir = Split-Path -Parent $raceCarSpecPath
        $carSpec = Get-Content -LiteralPath $raceCarSpecPath -Raw -Encoding UTF8 | ConvertFrom-Json
        $carVisual = $carSpec.visual
        $liveryId = if (-not [string]::IsNullOrWhiteSpace($TruckLivery)) {
            $TruckLivery
        }
        else {
            [string]$carVisual.defaultLivery
        }
        $livery = @($carVisual.liveries) |
            Where-Object { $_.id -eq $liveryId } |
            Select-Object -First 1
        if ($null -eq $livery) {
            $known = (@($carVisual.liveries) | ForEach-Object { $_.id }) -join ', '
            throw "Unknown livery '$liveryId' for race car '$($carSpec.id)'; expected one of $known"
        }
        $health = 1.0
        if (-not [string]::IsNullOrWhiteSpace($TruckHealth)) {
            $parsedHealth = 0.0
            $parsedOk = [double]::TryParse(
                $TruckHealth.Trim(),
                [System.Globalization.NumberStyles]::Float,
                [System.Globalization.CultureInfo]::InvariantCulture,
                [ref]$parsedHealth)
            if (-not $parsedOk -or [double]::IsNaN($parsedHealth) -or
                [double]::IsInfinity($parsedHealth) -or
                $parsedHealth -lt 0.0 -or $parsedHealth -gt 1.0) {
                throw "-TruckHealth must be a finite number in 0..1, got '$TruckHealth'"
            }
            $health = $parsedHealth
        }
        $stage = @($carSpec.damage.stages) |
            Where-Object { $health -ge [double]$_.healthRatioMin } |
            Sort-Object { [double]$_.healthRatioMin } -Descending |
            Select-Object -First 1
        $modelField = if ($null -ne $stage) { [string]$stage.modelField } else { 'bodyModel' }
        $bodyFile = if ($modelField -eq 'bodyModelDamaged') {
            [string]$livery.bodyModelDamaged
        }
        else {
            [string]$livery.bodyModel
        }
        if ([string]::IsNullOrWhiteSpace($TruckBody)) {
            $TruckBody = Join-Path $carSpecDir $bodyFile
        }
        if ([string]::IsNullOrWhiteSpace($TruckWheel)) {
            $TruckWheel = Join-Path $carSpecDir ([string]$carVisual.wheelModel)
        }
        if ([string]::IsNullOrWhiteSpace($TruckManifest)) {
            $TruckManifest = Join-Path $carSpecDir ([string]$carVisual.manifest)
        }
    }
    if (-not [string]::IsNullOrWhiteSpace($TruckBody)) { $raceModelSpecs += "truck_body=$TruckBody" }
    if (-not [string]::IsNullOrWhiteSpace($TruckWheel)) { $raceModelSpecs += "truck_wheel=$TruckWheel" }
    if (-not [string]::IsNullOrWhiteSpace($TruckWheelFront)) { $raceModelSpecs += "truck_wheel_front=$TruckWheelFront" }
    if (-not [string]::IsNullOrWhiteSpace($TruckWheelRear)) { $raceModelSpecs += "truck_wheel_rear=$TruckWheelRear" }
    if (-not [string]::IsNullOrWhiteSpace($TruckWheelFrontRight)) { $raceModelSpecs += "truck_wheel_front_right=$TruckWheelFrontRight" }
    if (-not [string]::IsNullOrWhiteSpace($TruckWheelRearRight)) { $raceModelSpecs += "truck_wheel_rear_right=$TruckWheelRearRight" }
    if (-not [string]::IsNullOrWhiteSpace($WorldManifest)) {
        if (-not [System.IO.Path]::IsPathRooted($WorldManifest)) {
            $WorldManifest = Join-Path $root $WorldManifest
        }
        if (-not (Test-Path -LiteralPath $WorldManifest -PathType Leaf)) {
            throw "World manifest not found: $WorldManifest"
        }
        if ([string]::IsNullOrWhiteSpace($WorldModel)) {
            $worldManifestData = $null
            try {
                $worldManifestData = Get-Content -LiteralPath $WorldManifest -Raw -Encoding UTF8 | ConvertFrom-Json
            }
            catch {
                throw "Invalid world manifest JSON '$WorldManifest': $($_.Exception.Message)"
            }
            $worldFile = [string]$worldManifestData.file
            if ([string]::IsNullOrWhiteSpace($worldFile)) {
                throw "World manifest '$WorldManifest' is missing a non-empty 'file' field."
            }
            $worldManifestDir = Split-Path -Parent $WorldManifest
            $worldFileName = [System.IO.Path]::GetFileName($worldFile)
            $worldStem = [System.IO.Path]::GetFileNameWithoutExtension($worldFileName)
            $worldCooked = Join-Path $worldManifestDir ($worldStem + '.ocpk')
            $worldRaw = Join-Path $worldManifestDir $worldFile
            if (Test-Path -LiteralPath $worldCooked -PathType Leaf) {
                $WorldModel = $worldCooked
            }
            elseif (Test-Path -LiteralPath $worldRaw -PathType Leaf) {
                $WorldModel = $worldRaw
            }
            else {
                throw "World model for manifest '$WorldManifest' not found: expected '$worldCooked' or '$worldRaw'"
            }
        }
    }
    if (-not [string]::IsNullOrWhiteSpace($Track)) {
        if (-not [System.IO.Path]::IsPathRooted($Track)) {
            $Track = Join-Path $root $Track
        }
        if (-not (Test-Path -LiteralPath $Track -PathType Leaf)) {
            throw "Track package not found: $Track"
        }
        $trackDir = Split-Path -Parent $Track
        $trackWorld = Join-Path $trackDir 'world.glb'
        if ([string]::IsNullOrWhiteSpace($WorldModel) -and
            [string]::IsNullOrWhiteSpace($WorldManifest) -and
            (Test-Path -LiteralPath $trackWorld -PathType Leaf)) {
            $WorldModel = $trackWorld
        }
    }
    if (-not [string]::IsNullOrWhiteSpace($WorldModel)) { $raceModelSpecs += "world=$WorldModel" }
}

$bridge = $null
$client = $null
$bridgePortPid = 0
$logDir = $null
$result = 0

function Test-TcpPort {
    param([int]$Port)

    $tcp = New-Object System.Net.Sockets.TcpClient
    try {
        $tcp.Connect('127.0.0.1', $Port)
        return $true
    }
    catch {
        return $false
    }
    finally {
        $tcp.Dispose()
    }
}

function Get-PortListenerPid {
    param([int]$Port)

    try {
        $connection = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction Stop |
            Select-Object -First 1
        if ($null -ne $connection) {
            return [int]$connection.OwningProcess
        }
    }
    catch {
        # Windows releases without the NetTCPIP cmdlets fall back to netstat.
    }

    $line = netstat -ano -p tcp 2>$null |
        Select-String -Pattern "^\s*TCP\s+\S+:$Port\s+\S+\s+LISTENING\s+(\d+)\s*$" |
        Select-Object -First 1
    if ($null -ne $line) {
        return [int]$line.Matches[0].Groups[1].Value
    }
    return 0
}

function Get-JavaMajor {
    param([string]$JavaExe)

    if (-not (Test-Path $JavaExe -PathType Leaf)) {
        return 0
    }
    try {
        # Redirect streams through ProcessStartInfo: `java -version` writes to
        # stderr, and Windows PowerShell 5.1 turns native stderr into a
        # terminating error while ErrorActionPreference is Stop.
        $info = New-Object System.Diagnostics.ProcessStartInfo
        $info.FileName = $JavaExe
        $info.Arguments = '-version'
        $info.UseShellExecute = $false
        $info.CreateNoWindow = $true
        $info.RedirectStandardError = $true
        $info.RedirectStandardOutput = $true
        $process = [System.Diagnostics.Process]::Start($info)
        $text = $process.StandardError.ReadToEnd() + $process.StandardOutput.ReadToEnd()
        $process.WaitForExit()
    }
    catch {
        return 0
    }
    if ($text -match 'version "(\d+)(?:\.(\d+))?') {
        $major = [int]$Matches[1]
        if ($major -eq 1 -and $Matches[2]) {
            $major = [int]$Matches[2]
        }
        return $major
    }
    return 0
}

function Find-Jdk {
    if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        $java = Join-Path $env:JAVA_HOME 'bin\java.exe'
        if ((Get-JavaMajor $java) -ge 17) {
            return $env:JAVA_HOME
        }
        Write-Host "JAVA_HOME points at a JDK older than 17, searching for another one: $env:JAVA_HOME"
    }

    $onPath = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($null -ne $onPath) {
        if ((Get-JavaMajor $onPath.Source) -ge 17) {
            return (Split-Path (Split-Path $onPath.Source -Parent) -Parent)
        }
    }

    $roots = @(
        'C:\Program Files\Eclipse Adoptium',
        'C:\Program Files\Java',
        'C:\Program Files\Microsoft',
        (Join-Path $env:LOCALAPPDATA 'Java')
        (Join-Path $env:USERPROFILE '.jdks')
    ) | Where-Object { Test-Path $_ -PathType Container }

    $candidates = @(
        foreach ($jdkRoot in $roots) {
            Get-ChildItem -Path $jdkRoot -Directory -ErrorAction SilentlyContinue | ForEach-Object {
                $java = Join-Path $_.FullName 'bin\java.exe'
                $major = Get-JavaMajor $java
                if ($major -ge 17) {
                    [PSCustomObject]@{ Home = $_.FullName; Major = $major }
                }
            }
        }
    )

    if ($candidates.Count -eq 0) {
        return $null
    }
    return ($candidates | Sort-Object -Property Major -Descending | Select-Object -First 1).Home
}

function Start-BridgeProcess {
    param(
        [string]$Project,
        [string]$Stdout,
        [string]$Stderr,
        [string]$ExtraArguments = ''
    )

    $arguments = "/d /s /c `"`"$gradle`" --no-daemon $Project $ExtraArguments --console=plain`""
    $cmdExe = $env:ComSpec
    if ([string]::IsNullOrWhiteSpace($cmdExe)) {
        $winRoot = if ([string]::IsNullOrWhiteSpace($env:SystemRoot)) { 'C:\Windows' } else { $env:SystemRoot }
        $cmdExe = Join-Path $winRoot 'System32\cmd.exe'
    }
    $process = Start-Process `
        -FilePath $cmdExe `
        -ArgumentList $arguments `
        -WorkingDirectory $root `
        -WindowStyle Hidden `
        -RedirectStandardOutput $Stdout `
        -RedirectStandardError $Stderr `
        -PassThru
    $null = $process.Handle
    return $process
}

function Stop-OwnedTree {
    param(
        [System.Diagnostics.Process]$Process,
        [int]$PortPid = 0
    )

    if ($null -ne $Process) {
        try {
            if (-not $Process.HasExited) {
                & taskkill.exe /PID $Process.Id /T /F 2>$null | Out-Null
                $null = $Process.WaitForExit(5000)
            }
        }
        catch {
            # The process already went away; nothing left to stop.
        }
    }

    if ($PortPid -gt 0) {
        try {
            $owner = Get-Process -Id $PortPid -ErrorAction Stop
            # The bridge listener is a JVM; do not kill an unrelated process that
            # happened to take the port after the bridge died.
            if ($null -ne $owner -and $owner.ProcessName -in @('java', 'javaw')) {
                & taskkill.exe /PID $PortPid /T /F 2>$null | Out-Null
            }
        }
        catch {
            # The bridge port belongs to nobody any more.
        }
    }
}

function Show-LogTail {
    param(
        [string]$Path,
        [int]$Lines = 20
    )

    if (Test-Path $Path -PathType Leaf) {
        Write-Host "--- $Path (last $Lines lines) ---"
        Get-Content $Path -Tail $Lines | ForEach-Object { Write-Host $_ }
        Write-Host '---'
    }
}

function Wait-BridgeReady {
    param(
        [System.Diagnostics.Process]$Process,
        [int]$Port,
        [string]$LogDirectory
    )

    $deadline = [DateTime]::UtcNow.AddSeconds(60)
    while ([DateTime]::UtcNow -lt $deadline) {
        if ($Process.HasExited) {
            Show-LogTail (Join-Path $LogDirectory 'bridge.err.log')
            Show-LogTail (Join-Path $LogDirectory 'bridge.out.log')
            throw "$hostLabel exited with code $($Process.ExitCode) before opening port $Port."
        }
        if (Test-TcpPort -Port $Port) {
            return (Get-PortListenerPid -Port $Port)
        }
        Start-Sleep -Milliseconds 400
    }

    Show-LogTail (Join-Path $LogDirectory 'bridge.err.log')
    Show-LogTail (Join-Path $LogDirectory 'bridge.out.log')
    throw "$hostLabel did not open port $Port within 60 seconds."
}

function Get-NewestSourceWriteTime {
    $inputs = @()
    $inputs += Get-ChildItem -Path (Join-Path $root 'render-client-rs\crates') -Recurse -File -ErrorAction SilentlyContinue |
        Where-Object { $_.Extension -eq '.rs' -or $_.Name -in @('Cargo.toml', 'build.rs') }
    foreach ($name in @('Cargo.toml', 'Cargo.lock')) {
        $path = Join-Path $root "render-client-rs\$name"
        if (Test-Path $path -PathType Leaf) {
            $inputs += Get-Item $path
        }
    }
    if ($inputs.Count -eq 0) {
        return [DateTime]::MinValue
    }
    return ($inputs | Measure-Object -Property LastWriteTime -Maximum).Maximum
}

function Invoke-NativeBuild {
    param([string]$LogDirectory)

    $cargoCommand = Get-Command cargo.exe -ErrorAction SilentlyContinue
    $cargoPath = $null
    if ($null -ne $cargoCommand) {
        $cargoPath = $cargoCommand.Source
    }
    else {
        $fallback = Join-Path $env:USERPROFILE '.cargo\bin\cargo.exe'
        if (Test-Path $fallback -PathType Leaf) {
            $cargoPath = $fallback
        }
    }
    if ($null -eq $cargoPath) {
        throw 'cargo.exe was not found. Install Rust (rustup) or add %USERPROFILE%\.cargo\bin to PATH.'
    }

    $stdout = Join-Path $LogDirectory 'build.out.log'
    $stderr = Join-Path $LogDirectory 'build.err.log'
    Write-Host 'Building the native client in release (first run can take several minutes)...'
    # Start-Process joins an array with plain spaces, so quote the manifest path
    # explicitly; repositories under a path with spaces would otherwise split it.
    $buildArguments = Join-ProcessArguments @('build', '--manifest-path', $manifest, '-p', 'oncraft-native', '--release')
    $build = Start-Process `
        -FilePath $cargoPath `
        -ArgumentList $buildArguments `
        -WorkingDirectory $root `
        -WindowStyle Hidden `
        -RedirectStandardOutput $stdout `
        -RedirectStandardError $stderr `
        -PassThru
    $null = $build.Handle
    $null = $build.WaitForExit()
    if ($build.ExitCode -ne 0) {
        Show-LogTail $stderr 40
        Show-LogTail $stdout 20
        throw "cargo build failed with code $($build.ExitCode). Full logs: $stdout"
    }
    Write-Host 'Native client built.'
}

function Ensure-NativeClient {
    param([string]$LogDirectory)

    $exeItem = Get-Item $exe -ErrorAction SilentlyContinue
    $needsBuild = $null -eq $exeItem
    if (-not $needsBuild) {
        $newestSource = Get-NewestSourceWriteTime
        $needsBuild = $newestSource -gt $exeItem.LastWriteTime
    }
    if ($needsBuild) {
        Invoke-NativeBuild -LogDirectory $LogDirectory
    }
    if (-not (Test-Path $exe -PathType Leaf)) {
        throw "Native client was not produced at $exe."
    }
}

function Join-ProcessArguments {
    param([string[]]$Arguments)

    $quoted = foreach ($argument in $Arguments) {
        if ($argument -match '[\s"]') {
            '"' + ($argument -replace '"', '\"') + '"'
        }
        else {
            $argument
        }
    }
    return ($quoted -join ' ')
}

function New-ClientArguments {
    param([switch]$Headless)

    $clientArgs = @()
    if ($Headless) {
        $clientArgs += @('--connect-seconds', '4', '--presentation', '--port', "$Port")
    }
    else {
        $clientArgs += @(
            '--window',
            '--width', '1600',
            '--height', '900',
            '--protocol', 'auto',
            '--backend', $Backend,
            '--port', "$Port"
        )
    }
    if ($Race) {
        $clientArgs += '--race'
        foreach ($modelSpec in $raceModelSpecs) {
            $clientArgs += @('--model', $modelSpec)
        }
    }
    if ($NetRender -and -not $Headless) {
        # The network demo is playable: the normal window owns the vehicle input keys and
        # sends SET_VEHICLE_INPUT over the existing render TCP transport. The headless smoke
        # client stays read-only, so the smoke assertions remain deterministic.
        $clientArgs += '--net-input'
    }
    if ($Fps -and -not $Headless) {
        $clientArgs += '--fps'
    }
    if ($Rpg -and -not $Headless) {
        $clientArgs += '--rpg'
    }
    if ($IronYard -and -not $Headless) {
        $clientArgs += '--iron-yard'
    }
    if ($DebugUi -and -not $Headless) {
        $clientArgs += '--debug-ui'
    }
    if (-not $Headless) {
        if (-not [string]::IsNullOrWhiteSpace($Sky)) {
            $clientArgs += @('--sky', $Sky)
        }
        if (-not [string]::IsNullOrWhiteSpace($Adapter)) {
            $clientArgs += @('--adapter', $Adapter)
        }
        if ($NoVsync) {
            $clientArgs += '--no-vsync'
        }
        if ($NoAudio) {
            $clientArgs += '--no-audio'
        }
        elseif (Test-Path $audioDir -PathType Container) {
            $clientArgs += @('--audio-dir', 'content/assets/audio')
        }
    }
    return $clientArgs
}

try {
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $logDir = Join-Path $root ".run\logs\$stamp-$PID"
    $null = New-Item -ItemType Directory -Path $logDir -Force
    Write-Host "OnCraft native logs: $logDir"

    if ($NetRender) {
        # Do not inherit stale ORG_GRADLE_PROJECT_netRender* variables from the
        # parent shell: only the switches passed to this launch may enable
        # prediction, discovery, TLS or auth.
        foreach ($name in @(
            'netRenderPort', 'netRenderSmoke', 'netRenderTicks', 'netRenderInput',
            'netRenderPrediction', 'netRenderPredictionDelayTicks',
            'netRenderInterpolationDelayTicks', 'netRenderAnnounce',
            'netRenderRoomName', 'netRenderTls', 'netRenderTlsKeystore',
            'netRenderTlsPassword', 'netRenderTlsTruststore',
            'netRenderTlsTrustPassword', 'netRenderTlsClientAuth',
            'netRenderTlsServerName', 'netRenderAuthToken'
        )) {
            Remove-Item "Env:ORG_GRADLE_PROJECT_$name" -ErrorAction SilentlyContinue
        }
    }

    # Fail fast on the one TLS mistake the demo host always rejects: --tls on a
    # host/solo requires a keystore and its password.
    if ($NetRender -and $Tls -and ([string]::IsNullOrWhiteSpace($TlsKeystore) -or [string]::IsNullOrWhiteSpace($TlsPassword))) {
        throw '-Tls requires -TlsKeystore <path> and -TlsPassword <value>; the demo host rejects --tls without a keystore.'
    }

    if (-not (Test-Path $gradle -PathType Leaf)) {
        throw "Gradle wrapper not found: $gradle"
    }

    $jdk = Find-Jdk
    if ($null -eq $jdk) {
        throw 'Java 17+ was not found. Set JAVA_HOME, add java.exe to PATH, or install a JDK under C:\Program Files\Eclipse Adoptium\jdk-* or %LOCALAPPDATA%\Java.'
    }
    $env:JAVA_HOME = $jdk
    Write-Host "Using JDK: $jdk"

    if ($ClientOnly) {
        if (-not (Test-TcpPort -Port $Port)) {
            throw "Nothing is listening on 127.0.0.1:$Port. Start the bridge first or drop -ClientOnly."
        }
        Ensure-NativeClient -LogDirectory $logDir
        $clientArgs = New-ClientArguments
        Write-Host "Starting the native window without owning the bridge: $exe $($clientArgs -join ' ')"
        & $exe @clientArgs
        exit $LASTEXITCODE
    }

    if ((Test-TcpPort -Port $Port) -or ((Get-PortListenerPid -Port $Port) -ne 0)) {
        Write-Host "Port $Port is already occupied. Close the running bridge/game or pass -Port <n>."
        exit 2
    }

    # Build the host first so the 60 s readiness bound measures runtime startup,
    # not a cold Kotlin compilation. The build is hidden like the host itself.
    $buildOut = Join-Path $logDir 'bridge-build.out.log'
    $buildErr = Join-Path $logDir 'bridge-build.err.log'
    Write-Host "Building $hostLabel..."
    $bridgeBuild = Start-BridgeProcess `
        -Project $hostBuildProject `
        -Stdout $buildOut `
        -Stderr $buildErr
    $null = $bridgeBuild.WaitForExit()
    if ($bridgeBuild.ExitCode -ne 0) {
        Show-LogTail $buildErr 40
        Show-LogTail $buildOut 20
        throw "$hostLabel build failed with code $($bridgeBuild.ExitCode). Full logs: $buildErr"
    }

    if ($NetRender) {
        # Keep the demo alive until the launcher stops it: a bounded --smoke host can
        # exit during a cold native build, before the smoke client ever connects.
        # --net-input makes the local client follow native input instead of the script.
        $bridgeExtra = "-PnetRenderPort=$Port -PnetRenderInput=true"
        # Prediction is opt-in and additive; the properties mirror the demo CLI's
        # --prediction / --prediction-delay-ticks / --interpolation-delay-ticks flags.
        if ($Prediction -or $PredictionDelayTicks -gt 0 -or $InterpolationDelayTicks -gt 0) {
            $bridgeExtra = "$bridgeExtra -PnetRenderPrediction=true"
        }
        if ($PredictionDelayTicks -gt 0) {
            $bridgeExtra = "$bridgeExtra -PnetRenderPredictionDelayTicks=$PredictionDelayTicks"
        }
        if ($InterpolationDelayTicks -gt 0) {
            $bridgeExtra = "$bridgeExtra -PnetRenderInterpolationDelayTicks=$InterpolationDelayTicks"
        }
        # Discovery / TLS / auth: passed as ORG_GRADLE_PROJECT_* environment
        # variables (read by :net-render-demo:runSolo) instead of -P flags, so
        # paths and passwords with spaces survive the cmd argument chain. The
        # secrets are never echoed: Start-BridgeProcess does not log them and
        # the demo CLI never prints --tls-password / --auth-token values.
        if ($Announce) { $env:ORG_GRADLE_PROJECT_netRenderAnnounce = 'true' }
        if ($RoomName) { $env:ORG_GRADLE_PROJECT_netRenderRoomName = $RoomName }
        if ($Tls) { $env:ORG_GRADLE_PROJECT_netRenderTls = 'true' }
        if ($TlsKeystore) { $env:ORG_GRADLE_PROJECT_netRenderTlsKeystore = $TlsKeystore }
        if ($TlsPassword) { $env:ORG_GRADLE_PROJECT_netRenderTlsPassword = $TlsPassword }
        if ($TlsTruststore) { $env:ORG_GRADLE_PROJECT_netRenderTlsTruststore = $TlsTruststore }
        if ($TlsTrustPassword) { $env:ORG_GRADLE_PROJECT_netRenderTlsTrustPassword = $TlsTrustPassword }
        if ($TlsClientAuth) { $env:ORG_GRADLE_PROJECT_netRenderTlsClientAuth = 'true' }
        if ($TlsServerName) { $env:ORG_GRADLE_PROJECT_netRenderTlsServerName = $TlsServerName }
        if ($AuthToken) { $env:ORG_GRADLE_PROJECT_netRenderAuthToken = $AuthToken }
    }
    else {
        $bridgeExtra = "-Doncraft.render.port=$Port"
        if ($Race -and -not [string]::IsNullOrWhiteSpace($Preset)) {
            $presetArgument = Join-ProcessArguments @("-Doncraft.race.preset=$Preset")
            $bridgeExtra = "$bridgeExtra $presetArgument"
        }
        if ($Skinned) {
            $bridgeExtra = "$bridgeExtra -Doncraft.race.skinned=true"
        }
        if ($Race) {
            # Paths reach :race-demo:run as Gradle properties (ORG_GRADLE_PROJECT_*),
            # which build.gradle.kts forwards as oncraft.race.model.* system properties.
            # Synchronize all slots so a stale variable from the parent shell is never
            # forwarded when this invocation omits that model/manifest.
            if (-not [string]::IsNullOrWhiteSpace($TruckBody)) { $env:ORG_GRADLE_PROJECT_raceModelBody = $TruckBody } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceModelBody -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($TruckWheel)) { $env:ORG_GRADLE_PROJECT_raceModelWheel = $TruckWheel } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceModelWheel -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($TruckWheelFront)) { $env:ORG_GRADLE_PROJECT_raceModelWheelFront = $TruckWheelFront } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceModelWheelFront -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($TruckWheelRear)) { $env:ORG_GRADLE_PROJECT_raceModelWheelRear = $TruckWheelRear } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceModelWheelRear -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($TruckWheelFrontRight)) { $env:ORG_GRADLE_PROJECT_raceModelWheelFrontRight = $TruckWheelFrontRight } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceModelWheelFrontRight -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($TruckWheelRearRight)) { $env:ORG_GRADLE_PROJECT_raceModelWheelRearRight = $TruckWheelRearRight } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceModelWheelRearRight -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($TruckManifest)) { $env:ORG_GRADLE_PROJECT_raceModelManifest = $TruckManifest } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceModelManifest -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($raceCarSpecPath)) { $env:ORG_GRADLE_PROJECT_raceModelCar = $raceCarSpecPath } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceModelCar -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($TruckLivery)) { $env:ORG_GRADLE_PROJECT_raceModelLivery = $TruckLivery } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceModelLivery -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($TruckHealth)) { $env:ORG_GRADLE_PROJECT_raceModelHealth = $TruckHealth } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceModelHealth -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($WorldModel)) { $env:ORG_GRADLE_PROJECT_raceWorldModel = $WorldModel } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceWorldModel -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($WorldManifest)) { $env:ORG_GRADLE_PROJECT_raceWorldManifest = $WorldManifest } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceWorldManifest -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($WorldPosition)) { $env:ORG_GRADLE_PROJECT_raceWorldPosition = $WorldPosition } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceWorldPosition -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($WorldYaw)) { $env:ORG_GRADLE_PROJECT_raceWorldYaw = $WorldYaw } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceWorldYaw -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($WorldScale)) { $env:ORG_GRADLE_PROJECT_raceWorldScale = $WorldScale } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceWorldScale -ErrorAction SilentlyContinue }
            if (-not [string]::IsNullOrWhiteSpace($Track)) { $env:ORG_GRADLE_PROJECT_raceTrack = $Track } else { Remove-Item Env:ORG_GRADLE_PROJECT_raceTrack -ErrorAction SilentlyContinue }
        }
        if ($SmokeTest -and -not $Race -and -not $Destruction -and -not $Template -and -not $Fps -and -not $Rpg -and -not $IronYard) {
            $bridgeExtra = "$bridgeExtra -Doncraft.systemId=sol"
        }
    }
    $bridge = Start-BridgeProcess `
        -Project $hostProject `
        -ExtraArguments $bridgeExtra `
        -Stdout (Join-Path $logDir 'bridge.out.log') `
        -Stderr (Join-Path $logDir 'bridge.err.log')

    Write-Host "Waiting for 127.0.0.1:$Port (up to 60 s)..."
    $bridgePortPid = Wait-BridgeReady -Process $bridge -Port $Port -LogDirectory $logDir
    Write-Host "$hostLabel is listening on 127.0.0.1:$Port (pid $bridgePortPid)."

    if ($BridgeOnly) {
        Write-Host "$hostLabel only. Press Ctrl+C to stop it."
        while (-not $bridge.HasExited) {
            Start-Sleep -Milliseconds 500
        }
        throw "$hostLabel exited with code $($bridge.ExitCode)."
    }

    Ensure-NativeClient -LogDirectory $logDir

    if ($SmokeTest) {
        $smokeOut = Join-Path $logDir 'smoke.out.log'
        $smokeErr = Join-Path $logDir 'smoke.err.log'
        $smokeArgs = New-ClientArguments -Headless
        Write-Host "Smoke test: $exe $($smokeArgs -join ' ')"
        $smoke = Start-Process `
            -FilePath $exe `
            -ArgumentList (Join-ProcessArguments $smokeArgs) `
            -WorkingDirectory $root `
            -WindowStyle Hidden `
            -RedirectStandardOutput $smokeOut `
            -RedirectStandardError $smokeErr `
            -PassThru
        $null = $smoke.Handle
        if (-not $smoke.WaitForExit(90000)) {
            & taskkill.exe /PID $smoke.Id /T /F 2>$null | Out-Null
            throw "Smoke client did not exit within 90 seconds. See $smokeOut"
        }

        $smokeText = ''
        if (Test-Path $smokeOut -PathType Leaf) {
            $smokeText = Get-Content $smokeOut -Raw
            Write-Host $smokeText
        }
        $smokeErrText = ''
        if (Test-Path $smokeErr -PathType Leaf) {
            $smokeErrText = Get-Content $smokeErr -Raw
            if (-not [string]::IsNullOrWhiteSpace($smokeErrText)) {
                Write-Host $smokeErrText
            }
        }

        if ($smoke.ExitCode -ne 0) {
            throw "SMOKE FAIL: native client exited with code $($smoke.ExitCode). See $smokeOut and $smokeErr"
        }
        if ($NetRender) {
            if ($smokeText -notmatch '(?m)^(state|final):.*\bsystem=net-demo\b') {
                throw "SMOKE FAIL: no snapshot for system=net-demo was received. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bentities=[1-9]\d*') {
                throw "SMOKE FAIL: the network render snapshot has no entities. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bcamera=CHASE\b') {
                throw "SMOKE FAIL: the network render snapshot is not using the CHASE camera. See $smokeOut"
            }
            if ($bridge.HasExited -and $bridge.ExitCode -ne 0) {
                throw "SMOKE FAIL: net render demo exited with code $($bridge.ExitCode). See $logDir"
            }
            Write-Host "SMOKE PASS: network render snapshot for system=net-demo with entities and a CHASE camera received. Logs: $logDir"
        }
        elseif ($Race) {
            if ($smokeText -notmatch '(?m)^(state|final):.*\bsystem=race-demo\b') {
                throw "SMOKE FAIL: no race snapshot for system=race-demo was received. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bentities=[1-9]\d*') {
                throw "SMOKE FAIL: the race snapshot has no entities. See $smokeOut"
            }
            if ($Skinned -and $smokeText -notmatch '(?m)^(state|final):.*\bskinnedEntities=[1-9]\d*') {
                throw "SMOKE FAIL: the race snapshot has no skinned entities. See $smokeOut"
            }
            if ($raceModelSpecs.Count -gt 0 -and $smokeText -notmatch '(?m)^(state|final):.*\bmodelInstances=[1-9]\d*') {
                throw "SMOKE FAIL: the race snapshot has no model instances despite configured truck models. See $smokeOut"
            }
            Write-Host "SMOKE PASS: race snapshot for system=race-demo with entities received. Logs: $logDir"
        }
        elseif ($Destruction) {
            if ($smokeText -notmatch '(?m)^(state|final):.*\bsystem=destruction-demo\b') {
                throw "SMOKE FAIL: no destruction snapshot for system=destruction-demo was received. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bentities=[1-9]\d*') {
                throw "SMOKE FAIL: the destruction snapshot has no entities. See $smokeOut"
            }
            Write-Host "SMOKE PASS: destruction snapshot for system=destruction-demo with entities received. Logs: $logDir"
        }
        elseif ($Template) {
            if ($smokeText -notmatch '(?m)^(state|final):.*\bsystem=template-demo\b') {
                throw "SMOKE FAIL: no template snapshot for system=template-demo was received. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bentities=[1-9]\d*') {
                throw "SMOKE FAIL: the template snapshot has no entities. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bcamera=CHASE\b') {
                throw "SMOKE FAIL: the template snapshot is not using the CHASE camera. See $smokeOut"
            }
            Write-Host "SMOKE PASS: template snapshot for system=template-demo with entities and a CHASE camera received. Logs: $logDir"
        }
        elseif ($Fps) {
            if ($smokeText -notmatch '(?m)^(state|final):.*\bsystem=fps-demo\b') {
                throw "SMOKE FAIL: no FPS snapshot for system=fps-demo was received. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bentities=[1-9]\d*') {
                throw "SMOKE FAIL: the FPS snapshot has no entities. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bcamera=FIRST_PERSON\b') {
                throw "SMOKE FAIL: the FPS snapshot is not using the FIRST_PERSON camera. See $smokeOut"
            }
            Write-Host "SMOKE PASS: FPS snapshot for system=fps-demo with entities and a FIRST_PERSON camera received. Logs: $logDir"
        }
        elseif ($Rpg) {
            if ($smokeText -notmatch '(?m)^(state|final):.*\bsystem=rpg-demo\b') {
                throw "SMOKE FAIL: no RPG snapshot for system=rpg-demo was received. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bentities=[1-9]\d*') {
                throw "SMOKE FAIL: the RPG snapshot has no entities. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bcamera=FIRST_PERSON\b') {
                throw "SMOKE FAIL: the RPG snapshot is not using the FIRST_PERSON camera. See $smokeOut"
            }
            Write-Host "SMOKE PASS: RPG snapshot for system=rpg-demo with entities and a FIRST_PERSON camera received. Logs: $logDir"
        }
        elseif ($IronYard) {
            if ($smokeText -notmatch '(?m)^(state|final):.*\bsystem=iron-yard\b') {
                throw "SMOKE FAIL: no IRON YARD snapshot for system=iron-yard was received. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^(state|final):.*\bcamera=FIRST_PERSON\b') {
                throw "SMOKE FAIL: the IRON YARD snapshot is not using the FIRST_PERSON camera. See $smokeOut"
            }
            if ($smokeText -notmatch '(?m)^\s*iron-yard: hud=[a-z]+ objects=[1-9]\d* meshes=\d+') {
                throw "SMOKE FAIL: native client did not decode ironYardHud/ironYardScene channels. See $smokeOut"
            }
            Write-Host "SMOKE PASS: IRON YARD snapshot for system=iron-yard with a FIRST_PERSON camera received. Logs: $logDir"
        }
        else {
            if ($smokeText -notmatch '(?m)^(state|final):.*\bsystem=sol\b') {
                throw "SMOKE FAIL: no render state for system=sol was received. See $smokeOut"
            }
            Write-Host "SMOKE PASS: render state for system=sol received. Logs: $logDir"
        }
        $result = 0
    }
    else {
        $clientArgs = New-ClientArguments
        Write-Host "Starting the native window: $exe $($clientArgs -join ' ')"
        $client = Start-Process `
            -FilePath $exe `
            -ArgumentList (Join-ProcessArguments $clientArgs) `
            -WorkingDirectory $root `
            -WindowStyle Hidden `
            -RedirectStandardOutput (Join-Path $logDir 'client.out.log') `
            -RedirectStandardError (Join-Path $logDir 'client.err.log') `
            -PassThru
        $null = $client.Handle
        Write-Host 'Native client started. Close the game window to stop the bridge.'

        $bridgeDied = $false
        while (-not $client.WaitForExit(500)) {
            if ($bridge.HasExited) {
                $bridgeDied = $true
                & taskkill.exe /PID $client.Id /T /F 2>$null | Out-Null
                $null = $client.WaitForExit(5000)
                break
            }
        }

        if ($bridgeDied) {
            throw "$hostLabel exited with code $($bridge.ExitCode) while the native client was running."
        }
        if ($client.ExitCode -ne 0) {
            Show-LogTail (Join-Path $logDir 'client.err.log')
            Show-LogTail (Join-Path $logDir 'client.out.log')
            throw "Native client exited with code $($client.ExitCode). See client.err.log."
        }
        Write-Host "Native client closed. Logs: $logDir"
    }
}
catch {
    $result = 1
    Write-Host "OnCraft native launch failed: $($_.Exception.Message)"
    if ($null -ne $logDir) {
        Write-Host "Logs: $logDir"
    }
}
finally {
    if (-not $ClientOnly) {
        Stop-OwnedTree -Process $client
        Stop-OwnedTree -Process $bridge -PortPid $bridgePortPid
    }
}

exit $result
