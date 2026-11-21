$ErrorActionPreference = 'Stop'
if ($env:USERNAME -ne 'WDAGUtilityAccount') {
    throw 'Refusing to run outside Windows Sandbox.'
}
$env:ONCRAFT_FORCE_WARP = '1'
$env:ONCRAFT_SANDBOX_CONFIRMED = '1'
$env:PYTHONDONTWRITEBYTECODE = '1'
$results = 'C:\oncraft-results'
New-Item -ItemType Directory -Force -Path $results | Out-Null
Start-Transcript -Path (Join-Path $results 'rust-sandbox-transcript.txt') -Force
try {
    $client = 'C:\oncraft-src\render-client-rs\target\release\oncraft-native.exe'
    $python = 'C:\python313\python.exe'
    if (-not (Test-Path $client)) {
        throw "Rust client is not built: $client"
    }
    if (-not (Test-Path $python)) {
        throw "Sandbox Python not found: $python"
    }
    Set-Location 'C:\oncraft-src'
    # Previous runs must not leave a green PASS next to a failed new attempt.
    foreach ($stale in 'rust-dx12-warp-pass.txt', 'rust-sandbox-error.txt', 'rust-dx12-demo.txt') {
        $path = Join-Path $results $stale
        if (Test-Path $path) { Remove-Item $path -Force }
    }

    # 1. Common benchmark report v1 on the real DX12/WARP path.
    $benchmarkReport = Join-Path $results 'rust-dx12-benchmark.json'
    if (Test-Path $benchmarkReport) { Remove-Item $benchmarkReport -Force }
    $stdout = Join-Path $results 'rust-dx12-warp.stdout.txt'
    $stderr = Join-Path $results 'rust-dx12-warp.stderr.txt'
    $process = Start-Process -FilePath $client `
        -ArgumentList @(
            '--window', '--backend', 'dx12', '--adapter', 'warp', '--demo',
            '--no-audio', '--connect-seconds', '20', '--width', '1280', '--height', '720', '--no-vsync',
            '--benchmark-seconds', '30', '--warmup-seconds', '3',
            '--benchmark-report', $benchmarkReport, '--benchmark-scene', 'demo'
        ) `
        -WorkingDirectory 'C:\oncraft-src\render-client-rs' `
        -RedirectStandardOutput $stdout `
        -RedirectStandardError $stderr `
        -Wait -PassThru
    $exit = $process.ExitCode
    Set-Content -Path (Join-Path $results 'rust-dx12-exit.txt') -Value $exit
    $text = @()
    if (Test-Path $stdout) { $text += Get-Content -Raw -LiteralPath $stdout }
    if (Test-Path $stderr) { $text += Get-Content -Raw -LiteralPath $stderr }
    $combined = $text -join "`n"
    Set-Content -Path (Join-Path $results 'rust-dx12-warp.txt') -Value $combined
    if ($exit -ne 0) {
        throw "Rust DX12/WARP benchmark failed with exit code $exit. Output: $combined"
    }
    if ($combined -notmatch 'backend=dx12') { throw "DX12 backend was not selected: $combined" }
    if ($combined -notmatch 'demo=true') { throw "Demo snapshot was not loaded: $combined" }
    if ($combined -notmatch 'frames=[1-9][0-9]*') { throw "No frames were rendered: $combined" }
    if (-not (Test-Path $benchmarkReport)) { throw 'Rust benchmark report was not written.' }
    $report = Get-Content $benchmarkReport -Raw | ConvertFrom-Json
    if ($report.renderBenchmarkVersion -ne 1 -or $report.backend -ne 'dx12' -or
        $report.frames -le 0 -or $report.stopReason -ne 'DURATION') {
        throw 'Rust benchmark report does not satisfy the v1 contract.'
    }

    # 2. Window capture of the Rust client on the same scene.
    $rustCapture = Join-Path $results 'rust-dx12-demo.png'
    & cmd.exe /d /c "`"$python`" render-client-rs\tests\capture_native.py --client rust --backend dx12 --scene render-client-rs\fixtures\demo-scene-v1.json --exe `"$client`" --output `"$rustCapture`" --width 1600 --height 900 > `"$results\rust-capture.log`" 2>&1"
    if ($LASTEXITCODE -ne 0) { throw "Rust DX12 capture failed: $LASTEXITCODE (see rust-capture.log)" }

    # 3. Cross-backend composition gate: the host captured the same scene with
    # the same Rust client on OpenGL. Pixel identity is not required; HUD/text
    # presence, coverage and a coarse luminance grid are.
    $referenceCapture = Join-Path $results 'reference-gl-demo.png'
    if (-not (Test-Path $referenceCapture)) {
        throw "OpenGL reference capture is missing: $referenceCapture"
    }
    $compare = Join-Path $results 'rust-dx12-demo.compare.json'
    & cmd.exe /d /c "`"$python`" render-client-rs\tests\compare_reference.py --reference `"$referenceCapture`" --candidate `"$rustCapture`" --output `"$compare`" > `"$results\rust-compare.log`" 2>&1"
    if ($LASTEXITCODE -ne 0) { throw "Reference comparison failed: $LASTEXITCODE (see rust-compare.log)" }

    # 4. Live functional gate: the Rust DX12 client drives landing, facility,
    # dialogue, a choice and takeoff through the real Kotlin render-bridge.
    $env:JAVA_HOME = 'C:\jdk21'
    $env:PATH = "C:\jdk21\bin;$env:PATH"
    $live = Join-Path $results 'live'
    if (Test-Path $live) { Remove-Item $live -Recurse -Force }
    & cmd.exe /d /c "`"$python`" render-client-rs\tests\live_interactions.py --backend dx12 --output `"$live`" > `"$results\live-interactions.log`" 2>&1"
    if ($LASTEXITCODE -ne 0) { throw "DX12 live interaction gate failed: $LASTEXITCODE (see live-interactions.log)" }

    'PASS' | Set-Content -Path (Join-Path $results 'rust-dx12-warp-pass.txt')
}
catch {
    $_ | Out-String | Set-Content -Path (Join-Path $results 'rust-sandbox-error.txt')
    throw
}
finally {
    Stop-Transcript
    # Automated acceptance must not leave an 8 GB sandbox VM running.
    shutdown.exe /s /t 0
}
