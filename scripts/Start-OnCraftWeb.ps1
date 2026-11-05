[CmdletBinding()]
param(
    [switch]$SkipBuild
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$uiRoot = Join-Path $root 'ui-web'
$gradle = Join-Path $root 'gradlew.bat'
$comSpec = if ([string]::IsNullOrWhiteSpace($env:ComSpec)) {
    Join-Path $env:SystemRoot 'System32\cmd.exe'
}
else {
    $env:ComSpec
}
$renderPort = 4747
$webPort = 4780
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

function Find-AdoptiumJdk {
    $adoptiumRoot = 'C:\Program Files\Eclipse Adoptium'
    $candidates = @(
        Get-ChildItem -Path $adoptiumRoot -Directory -Filter 'jdk-*' -ErrorAction SilentlyContinue |
            ForEach-Object {
                $java = Join-Path $_.FullName 'bin\java.exe'
                $versionText = ($_.Name -replace '^jdk-', '') -replace '-.*$', ''
                $version = $null
                if ((Test-Path $java -PathType Leaf) -and
                    [version]::TryParse($versionText, [ref]$version) -and
                    $version.Major -ge 17) {
                    [PSCustomObject]@{
                        Home = $_.FullName
                        Name = $_.Name
                        Version = $version
                    }
                }
            }
    )

    return $candidates |
        Sort-Object -Property `
            @{ Expression = { $_.Version }; Descending = $true }, `
            @{ Expression = { $_.Name }; Descending = $true } |
        Select-Object -First 1
}

function Start-GradleBridge {
    param([string]$Stdout, [string]$Stderr)

    $arguments = "/d /s /c `"`"$gradle`" :render-bridge:run --console=plain`""
    $process = Start-Process `
        -FilePath $comSpec `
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
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $logDir = Join-Path $root ".run\logs\$stamp-web-$PID"
    $null = New-Item -ItemType Directory -Path $logDir -Force
    Write-Host "OnCraft logs: $logDir"

    if (-not (Test-Path $gradle -PathType Leaf)) {
        throw "Gradle wrapper not found: $gradle"
    }
    if (-not (Test-Path (Join-Path $uiRoot 'server\runtime-server.mjs') -PathType Leaf)) {
        throw "Web runtime adapter not found: $uiRoot"
    }
    $npm = Get-Command npm.cmd -ErrorAction SilentlyContinue
    $node = Get-Command node.exe -ErrorAction SilentlyContinue
    $programFiles = [Environment]::GetFolderPath([Environment+SpecialFolder]::ProgramFiles)
    $systemNode = Join-Path $programFiles 'nodejs\node.exe'
    $systemNpm = Join-Path $programFiles 'nodejs\npm.cmd'
    if ($null -eq $node -and (Test-Path $systemNode -PathType Leaf)) {
        $node = [PSCustomObject]@{ Source = $systemNode }
    }
    if ($null -eq $npm -and (Test-Path $systemNpm -PathType Leaf)) {
        $npm = [PSCustomObject]@{ Source = $systemNpm }
    }
    if ($null -eq $npm -or $null -eq $node) {
        throw 'Node.js and npm are required. Install Node.js LTS and reopen the launcher.'
    }

    if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        $java = Join-Path $env:JAVA_HOME 'bin\java.exe'
        if (-not (Test-Path $java -PathType Leaf)) {
            throw "JAVA_HOME does not contain java.exe: $env:JAVA_HOME"
        }
    }
    elseif ($null -eq (Get-Command java.exe -ErrorAction SilentlyContinue)) {
        $jdk = Find-AdoptiumJdk
        if ($null -eq $jdk) {
            throw 'Java 17+ was not found. Set JAVA_HOME or install a JDK under C:\Program Files\Eclipse Adoptium\jdk-*.'
        }
        $env:JAVA_HOME = $jdk.Home
        Write-Host "Using local JDK: $env:JAVA_HOME"
    }

    if (Test-TcpPort -Port $renderPort) {
        throw "Port $renderPort is occupied. Close the running OnCraft bridge or LWJGL instance first."
    }
    if (Test-TcpPort -Port $webPort) {
        throw "Port $webPort is occupied. Close the other web HUD instance first."
    }

    Push-Location $uiRoot
    try {
        if (-not (Test-Path 'node_modules' -PathType Container)) {
            Write-Host 'Installing web HUD dependencies…'
            if (Test-Path 'package-lock.json' -PathType Leaf) {
                & $npm.Source ci
            }
            else {
                & $npm.Source install
            }
            if ($LASTEXITCODE -ne 0) { throw "npm dependency installation failed with code $LASTEXITCODE." }
        }
        if (-not $SkipBuild) {
            Write-Host 'Building web HUD…'
            & $npm.Source run build
            if ($LASTEXITCODE -ne 0) { throw "Web HUD build failed with code $LASTEXITCODE." }
        }
    }
    finally {
        Pop-Location
    }

    $bridge = Start-GradleBridge `
        -Stdout (Join-Path $logDir 'bridge.out.log') `
        -Stderr (Join-Path $logDir 'bridge.err.log')

    $deadline = [DateTime]::UtcNow.AddSeconds(60)
    while (-not (Test-TcpPort -Port $renderPort)) {
        if ($bridge.HasExited) {
            throw "Render bridge exited with code $($bridge.ExitCode). See bridge.err.log."
        }
        if ([DateTime]::UtcNow -ge $deadline) {
            throw 'Render bridge did not open port 4747 within 60 seconds.'
        }
        Start-Sleep -Milliseconds 250
    }

    $client = Start-Process `
        -FilePath $node.Source `
        -ArgumentList 'server/runtime-server.mjs' `
        -WorkingDirectory $uiRoot `
        -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir 'web.out.log') `
        -RedirectStandardError (Join-Path $logDir 'web.err.log') `
        -PassThru
    $null = $client.Handle

    $deadline = [DateTime]::UtcNow.AddSeconds(15)
    $ready = $false
    while ([DateTime]::UtcNow -lt $deadline) {
        if ($client.HasExited) {
            throw "Web runtime exited with code $($client.ExitCode). See web.err.log."
        }
        try {
            $health = Invoke-RestMethod -Uri "http://127.0.0.1:$webPort/healthz" -TimeoutSec 1
            if ($health.ok) {
                $ready = $true
                break
            }
        }
        catch {
            Start-Sleep -Milliseconds 250
        }
    }
    if (-not $ready) {
        throw 'Web HUD did not open port 4780 within 15 seconds.'
    }

    Start-Process "http://127.0.0.1:$webPort"
    Write-Host 'OnCraft web HUD started. Keep this window open.'
    Write-Host 'Press Enter here to stop the web HUD and render bridge.'
    while (-not $client.HasExited -and -not $bridge.HasExited) {
        if ([Console]::KeyAvailable) {
            $null = [Console]::ReadLine()
            break
        }
        Start-Sleep -Milliseconds 250
    }

    if ($client.HasExited -and $client.ExitCode -ne 0) {
        throw "Web runtime exited with code $($client.ExitCode). See web.err.log."
    }
    if ($bridge.HasExited -and $bridge.ExitCode -ne 0) {
        throw "Render bridge exited with code $($bridge.ExitCode). See bridge.err.log."
    }
}
catch {
    $result = 1
    Write-Host "OnCraft web launch failed: $($_.Exception.Message)"
    if ($null -ne $logDir) {
        Write-Host "Logs: $logDir"
    }
}
finally {
    Stop-OwnedTree -Process $client
    Stop-OwnedTree -Process $bridge
}

exit $result
