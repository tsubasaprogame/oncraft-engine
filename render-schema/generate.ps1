[CmdletBinding()]
param(
    [string]$Protoc = $env:PROTOC,
    [switch]$SkipDefenderScan
)

$ErrorActionPreference = "Stop"

$schemaRoot = $PSScriptRoot
$protoRoot = Join-Path $schemaRoot "proto"
$protoFile = Join-Path $protoRoot "oncraft/render/v2/render_contract.proto"
$genKotlin = Join-Path $schemaRoot "generated/kotlin"
$genRust = Join-Path $schemaRoot "generated/rust"

$protocUrl = "https://repo1.maven.org/maven2/com/google/protobuf/protoc/3.25.5/protoc-3.25.5-windows-x86_64.exe"
$protocSha256 = "b0a77918138b42de5692c94ad5c099c203cede89b1132acc614ddffc82672da9"

if (-not $Protoc) {
    $tools = Join-Path $schemaRoot ".tools"
    New-Item -ItemType Directory -Force -Path $tools | Out-Null
    $Protoc = Join-Path $tools "protoc-3.25.5.exe"

    if (-not (Test-Path $Protoc)) {
        Write-Host "Downloading protoc 3.25.5 from Maven Central..."
        Invoke-WebRequest -Uri $protocUrl -OutFile $Protoc -UseBasicParsing
    }

    $actual = (Get-FileHash $Protoc -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $protocSha256) {
        throw "protoc SHA-256 mismatch: expected $protocSha256, got $actual"
    }

    if (-not $SkipDefenderScan -and (Get-Command Start-MpScan -ErrorAction SilentlyContinue)) {
        Write-Host "Scanning protoc with Windows Defender..."
        Start-MpScan -ScanType CustomScan -ScanPath $Protoc
    }
}

$version = & $Protoc --version
if ($LASTEXITCODE -ne 0) { throw "protoc --version failed" }
Write-Host "Using $version"

New-Item -ItemType Directory -Force -Path $genKotlin | Out-Null
New-Item -ItemType Directory -Force -Path $genRust | Out-Null

# Remove only generated Kotlin/Java so deleted messages do not leave stale files.
$kotlinPackage = Join-Path $genKotlin "org/oncraft/render/schema/v2"
if (Test-Path $kotlinPackage) {
    Remove-Item -Recurse -Force -Path $kotlinPackage
}

& $Protoc "--kotlin_out=$genKotlin" "--java_out=$genKotlin" "-I" $protoRoot $protoFile
if ($LASTEXITCODE -ne 0) { throw "protoc Kotlin/Java codegen failed" }

$env:PROTOC = $Protoc
cargo run --manifest-path (Join-Path $schemaRoot "codegen/Cargo.toml")
if ($LASTEXITCODE -ne 0) { throw "Rust codegen failed" }

Write-Host "Regenerated Kotlin/Java in $genKotlin"
Write-Host "Regenerated Rust in $genRust"
