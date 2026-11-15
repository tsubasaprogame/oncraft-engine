$ErrorActionPreference = 'Stop'
if ($env:USERNAME -ne 'WDAGUtilityAccount') {
    throw 'Refusing to run outside Windows Sandbox.'
}
$env:ONCRAFT_FORCE_WARP = '1'
$env:ONCRAFT_SANDBOX_CONFIRMED = '1'
$env:PYTHONDONTWRITEBYTECODE = '1'
$results = 'C:\oncraft-results'
New-Item -ItemType Directory -Force -Path $results | Out-Null
Start-Transcript -Path (Join-Path $results 'sandbox-transcript.txt') -Force
try {
    $work = 'C:\oncraft-work'
    New-Item -ItemType Directory -Force -Path "$work\render-dx12" | Out-Null
    & robocopy.exe 'C:\oncraft-src\render-dx12' "$work\render-dx12" /E /NFL /NDL /NJH /NJS /NP /XD 'C:\oncraft-src\render-dx12\build'
    if ($LASTEXITCODE -gt 7) { throw "Source copy failed: $LASTEXITCODE" }
    & robocopy.exe 'C:\oncraft-src\render-dx12\build\Debug' "$work\render-dx12\build\Debug" /E /NFL /NDL /NJH /NJS /NP
    if ($LASTEXITCODE -gt 7) { throw "Binary copy failed: $LASTEXITCODE" }
    & robocopy.exe 'C:\oncraft-src\sandbox' "$work\sandbox" /E /NFL /NDL /NJH /NJS /NP /XD 'C:\oncraft-src\sandbox\results'
    if ($LASTEXITCODE -gt 7) { throw "Sandbox script copy failed: $LASTEXITCODE" }
    & robocopy.exe 'C:\oncraft-src\render-bridge\build\install\render-bridge' "$work\bridge" /E /NFL /NDL /NJH /NJS /NP
    if ($LASTEXITCODE -gt 7) { throw "Bridge distribution copy failed: $LASTEXITCODE" }
    New-Item -ItemType Directory -Force -Path "$work\saves" | Out-Null
    # Real bridge inside the sandbox: prebuilt distribution, mapped JDK,
    # content from the read-only source tree, saves in the writable work dir.
    $env:JAVA_HOME = 'C:\jdk21'
    $env:JAVA_OPTS = "-Doncraft.templates.dir=C:\oncraft-src\content\templates " +
        "-Doncraft.systems.dir=C:\oncraft-src\content\systems " +
        "-Doncraft.saves.dir=$work\saves"
    $env:ONCRAFT_BRIDGE_EXE = "$work\bridge\bin\render-bridge.bat"
    $env:ONCRAFT_BRIDGE_CWD = 'C:\oncraft-src'

    $python = 'C:\python313\python.exe'
    if (-not (Test-Path $python)) { throw "Sandbox Python not found: $python" }
    Set-Location $work
    & $python 'render-dx12\tests\meshlet_root_binding_tests.py'
    if ($LASTEXITCODE -ne 0) { throw 'Static root-binding check failed.' }
    & 'C:\cmake\ctest.exe' --test-dir 'render-dx12\build' -C Debug --output-on-failure
    if ($LASTEXITCODE -ne 0) { throw 'Sandbox CTest regression failed.' }
    $emptyLog = Join-Path $results 'empty-capture.log'
    & cmd.exe /d /c "`"$python`" render-dx12\tests\capture_empty_activities.py > `"$emptyLog`" 2>&1"
    if ($LASTEXITCODE -ne 0) { throw "Empty activities capture failed: $LASTEXITCODE (see empty-capture.log)" }
    $interactionLog = Join-Path $results 'interaction-capture.log'
    & cmd.exe /d /c "`"$python`" render-dx12\tests\capture_interactions.py > `"$interactionLog`" 2>&1"
    if ($LASTEXITCODE -ne 0) { throw "Interaction captures failed: $LASTEXITCODE (see interaction-capture.log)" }
    $liveLog = Join-Path $results 'live-interactions.log'
    & cmd.exe /d /c "`"$python`" render-dx12\tests\live_interactions.py > `"$liveLog`" 2>&1"
    if ($LASTEXITCODE -ne 0) { throw "Live interactions failed: $LASTEXITCODE (see live-interactions.log)" }
    # Common benchmark report v1 on WARP: real frame intervals and GPU
    # timestamps, but explicitly not a performance acceptance (see limitations).
    $benchmarkReport = Join-Path $work 'render-dx12\build\benchmark-report.json'
    if (Test-Path $benchmarkReport) { Remove-Item $benchmarkReport -Force }
    $benchmarkLog = Join-Path $results 'dx12-benchmark.log'
    & cmd.exe /d /c "`"$work\render-dx12\build\Debug\oncraft-render-dx12.exe`" --adapter warp --demo --demo-scene stress --stress-count 2000 --hidden --borderless --no-audio --width 1920 --height 1080 --warmup-seconds 5 --benchmark-seconds 60 --benchmark-scene stress-2000 --benchmark-seed 0 --benchmark-report `"$benchmarkReport`" > `"$benchmarkLog`" 2>&1"
    if ($LASTEXITCODE -ne 0) { throw "DX12 benchmark failed: $LASTEXITCODE (see dx12-benchmark.log)" }
    if (-not (Test-Path $benchmarkReport)) { throw 'DX12 benchmark report was not written.' }
    $report = Get-Content $benchmarkReport -Raw | ConvertFrom-Json
    if ($report.renderBenchmarkVersion -ne 1 -or $report.backend -ne 'dx12' -or
        $report.frames -le 0 -or $report.stopReason -ne 'DURATION') {
        throw 'DX12 benchmark report does not satisfy the v1 contract.'
    }
    & $python 'render-dx12\tests\planet_meshlet_hiz_lod_stress.py'
    if ($LASTEXITCODE -ne 0) { throw "WARP Hi-Z/LOD acceptance failed with exit code $LASTEXITCODE" }
    & $python 'render-dx12\tests\planet_meshlet_stress.py'
    $testExit = $LASTEXITCODE
    if ($testExit -ne 0) { throw "WARP meshlet regression failed with exit code $testExit" }
}
catch {
    $_ | Out-String | Set-Content -Path (Join-Path $results 'sandbox-error.txt')
    throw
}
finally {
    if (Test-Path 'C:\oncraft-work\render-dx12\build') {
        Copy-Item 'C:\oncraft-work\render-dx12\build\*.json' $results -Force -ErrorAction SilentlyContinue
        Copy-Item 'C:\oncraft-work\render-dx12\build\*.png' $results -Force -ErrorAction SilentlyContinue
        Copy-Item 'C:\oncraft-work\render-dx12\build\render-*.txt' $results -Force -ErrorAction SilentlyContinue
        Copy-Item 'C:\oncraft-work\render-dx12\build\empty-activities.txt' $results -Force -ErrorAction SilentlyContinue
        Copy-Item 'C:\oncraft-work\render-dx12\build\empty-activities-client.log' $results -Force -ErrorAction SilentlyContinue
        Copy-Item 'C:\oncraft-work\render-dx12\build\bridge-interactions.log' $results -Force -ErrorAction SilentlyContinue
    }
    Stop-Transcript
    # Automated acceptance must not leave an 8 GB sandbox VM running.
    shutdown.exe /s /t 0
}
