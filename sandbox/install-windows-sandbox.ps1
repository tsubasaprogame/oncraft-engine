$ErrorActionPreference = 'Stop'
$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$principal = [Security.Principal.WindowsPrincipal]::new($identity)
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Administrator privileges are required.'
}
$results = Join-Path $PSScriptRoot 'results'
New-Item -ItemType Directory -Force -Path $results | Out-Null
$log = Join-Path $results 'install-dism.log'
& "$env:WINDIR\System32\dism.exe" /Online /English /Enable-Feature /FeatureName:Containers-DisposableClientVM /All /NoRestart /LogLevel:4 /LogPath:$log
$exitCode = $LASTEXITCODE
Set-Content -Path (Join-Path $results 'install-exit-code.txt') -Value $exitCode
exit $exitCode
