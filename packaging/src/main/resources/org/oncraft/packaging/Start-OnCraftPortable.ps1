[CmdletBinding()]
param(
    [switch]$SmokeTest,
    [string]$Preset = '',
    [int]$Port = 4747,
    [ValidateSet('auto', 'dx12', 'vulkan', 'gl')]
    [string]$Backend = 'auto',
    [ValidateSet('', 'auto', 'warp')]
    [string]$Adapter = '',
    [switch]$NoAudio,
    [switch]$NoVsync,
    [switch]$ResolveJavaOnly,
    [string]$MainClass = 'org.oncraft.race.demo.RaceDemoMainKt',
    [string]$AppLabel = 'race demo',
    [string]$ClientArgs = '',
    [string]$SmokeClientArgs = '',
    [string]$SmokeSystemId = 'race-demo'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

# Everything is resolved relative to the extracted package, never to the current directory.
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$nativeExe = Join-Path $root 'oncraft-native.exe'
$appLib = Join-Path $root 'app\lib\*'
$mainClass = $MainClass
if ([string]::IsNullOrWhiteSpace($Preset)) {
    $defaultPreset = Join-Path $root 'config\forza-superbee.preset.json'
    if (Test-Path $defaultPreset -PathType Leaf) {
        $Preset = $defaultPreset
    }
}

$demo = $null
$client = $null
$demoPortPid = 0
$logDir = $null
$result = 1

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
        # Redirect streams through ProcessStartInfo: `java -version` writes to stderr and
        # Windows PowerShell 5.1 turns native stderr into a terminating error here.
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
    }

    $onPath = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($null -ne $onPath -and (Get-JavaMajor $onPath.Source) -ge 17) {
        return (Split-Path (Split-Path $onPath.Source -Parent) -Parent)
    }

    $roots = @(
        'C:\Program Files\Eclipse Adoptium',
        'C:\Program Files\Java',
        'C:\Program Files\Microsoft',
        (Join-Path $env:LOCALAPPDATA 'Java')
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

function Resolve-JavaExecutable {
    # Prefer the runtime bundled next to the package; only fall back to a system JDK
    # when runtime\bin\java.exe is absent.
    $bundled = Join-Path $root 'runtime\bin\java.exe'
    if (Test-Path $bundled -PathType Leaf) {
        Write-Host "Using bundled runtime: $(Join-Path $root 'runtime')"
        return $bundled
    }

    $jdk = Find-Jdk
    if ($null -eq $jdk) {
        throw 'Bundled Java runtime is missing (runtime\bin\java.exe) and Java 17+ was not found. Set JAVA_HOME, add java.exe to PATH, or install a JDK under C:\Program Files\Eclipse Adoptium, C:\Program Files\Java, C:\Program Files\Microsoft or %LOCALAPPDATA%\Java.'
    }
    Write-Host "Using JDK: $jdk"
    return (Join-Path $jdk 'bin\java.exe')
}

function Show-LogTail {
    param([string]$Path, [int]$Lines = 20)

    if (Test-Path $Path -PathType Leaf) {
        Write-Host "--- $Path (last $Lines lines) ---"
        Get-Content $Path -Tail $Lines | ForEach-Object { Write-Host $_ }
        Write-Host '---'
    }
}

function Stop-OwnedTree {
    param([System.Diagnostics.Process]$Process, [int]$PortPid = 0)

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
            # Only kill a JVM listener; never an unrelated process that reused the port.
            if ($null -ne $owner -and $owner.ProcessName -in @('java', 'javaw')) {
                & taskkill.exe /PID $PortPid /T /F 2>$null | Out-Null
            }
        }
        catch {
            # The port belongs to nobody any more.
        }
    }
}

function Wait-DemoReady {
    param([System.Diagnostics.Process]$Process, [int]$Port, [string]$LogDirectory)

    $deadline = [DateTime]::UtcNow.AddSeconds(60)
    while ([DateTime]::UtcNow -lt $deadline) {
        if ($Process.HasExited) {
            Show-LogTail (Join-Path $LogDirectory 'demo.err.log')
            Show-LogTail (Join-Path $LogDirectory 'demo.out.log')
            throw "$AppLabel exited with code $($Process.ExitCode) before opening port $Port."
        }
        if (Test-TcpPort -Port $Port) {
            return (Get-PortListenerPid -Port $Port)
        }
        Start-Sleep -Milliseconds 400
    }

    Show-LogTail (Join-Path $LogDirectory 'demo.err.log')
    Show-LogTail (Join-Path $LogDirectory 'demo.out.log')
    throw "$AppLabel did not open port $Port within 60 seconds."
}

if ($ResolveJavaOnly) {
    try {
        $resolvedJava = Resolve-JavaExecutable
        Write-Host "Java executable: $resolvedJava"
        exit 0
    }
    catch {
        Write-Host "OnCraft portable launch failed: $($_.Exception.Message)"
        exit 1
    }
}

try {
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $logDir = Join-Path $root ".run\logs\$stamp-$PID"
    $null = New-Item -ItemType Directory -Path $logDir -Force
    Write-Host "OnCraft $AppLabel logs: $logDir"

    if (-not (Test-Path $nativeExe -PathType Leaf)) {
        throw "Native client is missing: $nativeExe"
    }
    if (-not [string]::IsNullOrWhiteSpace($Preset) -and -not (Test-Path $Preset -PathType Leaf)) {
        throw "Vehicle preset is missing: $Preset"
    }
    if ((Test-TcpPort -Port $Port) -or ((Get-PortListenerPid -Port $Port) -ne 0)) {
        Write-Host "Port $Port is already occupied. Close the running app/client or pass -Port <n>."
        exit 2
    }

    $javaExe = Resolve-JavaExecutable

    $jvmArgumentLine = '-Doncraft.render.port=' + $Port
    if (-not [string]::IsNullOrWhiteSpace($Preset)) {
        $jvmArgumentLine += ' -Doncraft.race.preset="' + $Preset + '"'
    }
    $jvmArgumentLine += ' -cp "' + $appLib + '" ' + $mainClass
    $demo = Start-Process `
        -FilePath $javaExe `
        -ArgumentList $jvmArgumentLine `
        -WorkingDirectory $root `
        -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir 'demo.out.log') `
        -RedirectStandardError (Join-Path $logDir 'demo.err.log') `
        -PassThru
    $null = $demo.Handle

    Write-Host "Waiting for 127.0.0.1:$Port (up to 60 s)..."
    $demoPortPid = Wait-DemoReady -Process $demo -Port $Port -LogDirectory $logDir
    Write-Host "$AppLabel is listening on 127.0.0.1:$Port (pid $demoPortPid)."

    if ([string]::IsNullOrWhiteSpace($SmokeClientArgs)) {
        $SmokeClientArgs = '--race --connect-seconds 4 --presentation --port ' + $Port
    }
    if ([string]::IsNullOrWhiteSpace($ClientArgs)) {
        $ClientArgs = '--race --window --width 1600 --height 900 --protocol auto --backend ' + $Backend + ' --port ' + $Port
        if (-not [string]::IsNullOrWhiteSpace($Adapter)) {
            $ClientArgs += ' --adapter ' + $Adapter
        }
        if ($NoVsync) {
            $ClientArgs += ' --no-vsync'
        }
        if ($NoAudio) {
            $ClientArgs += ' --no-audio'
        }
    }

    if ($SmokeTest) {
        $smokeOut = Join-Path $logDir 'smoke.out.log'
        $smokeErr = Join-Path $logDir 'smoke.err.log'
        $smokeArgs = $SmokeClientArgs
        Write-Host "Smoke test: $nativeExe $smokeArgs"
        $smoke = Start-Process `
            -FilePath $nativeExe `
            -ArgumentList $smokeArgs `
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
        if (Test-Path $smokeErr -PathType Leaf) {
            $smokeErrorText = Get-Content $smokeErr -Raw
            if (-not [string]::IsNullOrWhiteSpace($smokeErrorText)) {
                Write-Host $smokeErrorText
            }
        }

        if ($smoke.ExitCode -ne 0) {
            throw "SMOKE FAIL: native client exited with code $($smoke.ExitCode). See $smokeOut and $smokeErr"
        }
        if ($smokeText -notmatch "(?m)^(state|final):.*\bsystem=$([regex]::Escape($SmokeSystemId))\b") {
            throw "SMOKE FAIL: no $SmokeSystemId snapshot for system=$SmokeSystemId was received. See $smokeOut"
        }
        if ($SmokeSystemId -eq 'iron-yard') {
            if ($smokeText -notmatch '(?m)^\s*iron-yard: hud=[a-z]+ objects=[1-9]\d* meshes=\d+') {
                throw "SMOKE FAIL: no Iron Yard hud/object payload was received. See $smokeOut"
            }
        }
        elseif ($smokeText -notmatch '(?m)^(state|final):.*\bentities=[1-9]\d*') {
            throw "SMOKE FAIL: the $SmokeSystemId snapshot has no entities. See $smokeOut"
        }
        Write-Host "SMOKE PASS: $SmokeSystemId snapshot received. Logs: $logDir"
        $result = 0
    }
    else {
        $clientArgs = $ClientArgs
        Write-Host "Starting the native window: $nativeExe $clientArgs"
        $client = Start-Process `
            -FilePath $nativeExe `
            -ArgumentList $clientArgs `
            -WorkingDirectory $root `
            -WindowStyle Hidden `
            -RedirectStandardOutput (Join-Path $logDir 'client.out.log') `
            -RedirectStandardError (Join-Path $logDir 'client.err.log') `
            -PassThru
        $null = $client.Handle
        Write-Host 'Native client started. Close the game window to stop the app.'

        $demoDied = $false
        while (-not $client.WaitForExit(500)) {
            if ($demo.HasExited) {
                $demoDied = $true
                & taskkill.exe /PID $client.Id /T /F 2>$null | Out-Null
                $null = $client.WaitForExit(5000)
                break
            }
        }

        if ($demoDied) {
            throw "$AppLabel exited with code $($demo.ExitCode) while the native client was running."
        }
        if ($client.ExitCode -ne 0) {
            Show-LogTail (Join-Path $logDir 'client.err.log')
            Show-LogTail (Join-Path $logDir 'client.out.log')
            throw "Native client exited with code $($client.ExitCode). See client.err.log."
        }
        Write-Host "Native client closed. Logs: $logDir"
        $result = 0
    }
}
catch {
    Write-Host "OnCraft portable launch failed: $($_.Exception.Message)"
    if ($null -ne $logDir) {
        Write-Host "Logs: $logDir"
    }
}
finally {
    Stop-OwnedTree -Process $client
    Stop-OwnedTree -Process $demo -PortPid $demoPortPid
}

exit $result