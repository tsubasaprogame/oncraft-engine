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

    $python = 'C:\python\Scripts\python.exe'
    if (-not (Test-Path $python)) { throw "Sandbox Python not found: $python" }
    Set-Location $work
    & $python 'render-dx12\tests\meshlet_root_binding_tests.py'
    if ($LASTEXITCODE -ne 0) { throw 'Static root-binding check failed.' }
    & 'C:\cmake\ctest.exe' --test-dir 'render-dx12\build' -C Debug --output-on-failure
    if ($LASTEXITCODE -ne 0) { throw 'Sandbox CTest regression failed.' }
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
    }
    Stop-Transcript
}
