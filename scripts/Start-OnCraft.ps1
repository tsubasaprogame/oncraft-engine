[CmdletBinding()]
param()

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$gradle = Join-Path $root 'gradlew.bat'
$port = 4747
$bridge = $null
$client = $null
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

function Start-GradleProcess {
    param(
        [string]$Project,
        [string]$Stdout,
        [string]$Stderr
    )

    $arguments = "/d /s /c `"`"$gradle`" $Project --console=plain`""
    $process = Start-Process `
        -FilePath $env:ComSpec `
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
    param([System.Diagnostics.Process]$Process)

    if ($null -ne $Process -and -not $Process.HasExited) {
        & taskkill.exe /PID $Process.Id /T /F 2>$null | Out-Null
        $Process.WaitForExit()
    }
}

try {
    if (-not (Test-Path $gradle -PathType Leaf)) {
        throw "Gradle wrapper not found: $gradle"
    }

    if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        $java = Join-Path $env:JAVA_HOME 'bin\java.exe'
        if (-not (Test-Path $java -PathType Leaf)) {
            throw "JAVA_HOME does not contain java.exe: $env:JAVA_HOME"
        }
    }
    elseif ($null -eq (Get-Command java.exe -ErrorAction SilentlyContinue)) {
        throw 'Java was not found. Set JAVA_HOME to JDK 17+ or add java.exe to PATH.'
    }

    if (Test-TcpPort -Port $port) {
        Write-Host "OnCraft is already running or port $port is occupied. Close that instance first."
        exit 2
    }

    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $logDir = Join-Path $root ".run\logs\$stamp-$PID"
    $null = New-Item -ItemType Directory -Path $logDir -Force
    Write-Host "OnCraft logs: $logDir"

    $bridge = Start-GradleProcess `
        -Project ':render-bridge:run' `
        -Stdout (Join-Path $logDir 'bridge.out.log') `
        -Stderr (Join-Path $logDir 'bridge.err.log')

    $deadline = [DateTime]::UtcNow.AddSeconds(60)
    $ready = $false
    while ([DateTime]::UtcNow -lt $deadline) {
        if ($bridge.HasExited) {
            throw "Render bridge exited with code $($bridge.ExitCode). See bridge.err.log."
        }
        if (Test-TcpPort -Port $port) {
            $ready = $true
            break
        }
        Start-Sleep -Milliseconds 250
    }
    if (-not $ready) {
        throw 'Render bridge did not open port 4747 within 60 seconds.'
    }

    $client = Start-GradleProcess `
        -Project ':render-lwjgl:run' `
        -Stdout (Join-Path $logDir 'client.out.log') `
        -Stderr (Join-Path $logDir 'client.err.log')
    Write-Host 'OnCraft started. Close the game window to stop the bridge.'
    $client.WaitForExit()

    if ($client.ExitCode -ne 0) {
        throw "LWJGL client exited with code $($client.ExitCode). See client.err.log."
    }
    Write-Host 'OnCraft closed.'
}
catch {
    $result = 1
    Write-Host "OnCraft launch failed: $($_.Exception.Message)"
    if ($null -ne $logDir) {
        Write-Host "Logs: $logDir"
    }
}
finally {
    Stop-OwnedTree -Process $client
    Stop-OwnedTree -Process $bridge
}

exit $result
