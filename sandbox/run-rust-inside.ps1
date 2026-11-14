$ErrorActionPreference = 'Stop'
if ($env:USERNAME -ne 'WDAGUtilityAccount') {
    throw 'Refusing to run outside Windows Sandbox.'
}
$env:ONCRAFT_FORCE_WARP = '1'
$env:ONCRAFT_SANDBOX_CONFIRMED = '1'
$results = 'C:\oncraft-results'
New-Item -ItemType Directory -Force -Path $results | Out-Null
Start-Transcript -Path (Join-Path $results 'rust-sandbox-transcript.txt') -Force
try {
    $client = 'C:\oncraft-src\render-client-rs\target\release\oncraft-native.exe'
    if (-not (Test-Path $client)) {
        throw "Rust client is not built: $client"
    }
    $stdout = Join-Path $results 'rust-dx12-warp.stdout.txt'
    $stderr = Join-Path $results 'rust-dx12-warp.stderr.txt'
    # Start-Process separates streams; PowerShell 5.1 turns native stderr into
    # a terminating error when it is merged under ErrorActionPreference=Stop.
    $process = Start-Process -FilePath $client `
        -ArgumentList @(
            '--window', '--backend', 'dx12', '--adapter', 'warp', '--demo',
            '--connect-seconds', '20', '--no-audio', '--width', '1280', '--height', '720'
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
        throw "Rust DX12/WARP run failed with exit code $exit. Output: $combined"
    }
    if ($combined -notmatch 'backend=dx12') {
        throw "DX12 backend was not selected. Output: $combined"
    }
    if ($combined -notmatch 'demo=true') {
        throw "Demo snapshot was not loaded. Output: $combined"
    }
    if ($combined -notmatch 'frames=[1-9][0-9]*') {
        throw "No frames were rendered. Output: $combined"
    }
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
