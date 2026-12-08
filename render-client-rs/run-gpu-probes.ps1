# Runs the ignored Vulkan acceptance probes serially.
#
# Several probes create their own Vulkan device. Running them in parallel on
# this host can trigger a driver access violation, so every binary is invoked
# with --test-threads=1 and one after another.
#
# Usage:
#   .\run-gpu-probes.ps1                 # all probes
#   .\run-gpu-probes.ps1 terrain         # probes whose name contains "terrain"

param(
    [string]$Filter = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$manifest = Join-Path $root "render-client-rs/Cargo.toml"

$probes = @(
    "pbr_gpu_probe",
    "hdr_gpu_probe",
    "shadow_gpu_probe",
    "ibl_gpu_probe",
    "post_gpu_probe",
    "ssao_flat_probe",
    "camera_frame_gpu_probe",
    "shared_shadow_gpu_probe",
    "terrain_gpu_probe",
    "particles_gpu_probe",
    "atmosphere_gpu_probe",
    "acceptance_scenes",
    "vegetation_gpu_probe",
    "terrain_normals_gpu_probe"
)

if ($Filter.Trim().Length -gt 0) {
    $probes = $probes | Where-Object { $_ -like "*$Filter*" }
}

if ($probes.Count -eq 0) {
    Write-Error "No probes match filter '$Filter'."
}

$failed = @()
foreach ($probe in $probes) {
    $testPath = Join-Path $root "render-client-rs/crates/wgpu-renderer/tests/$probe.rs"
    if (-not (Test-Path $testPath)) {
        Write-Host "skip $probe (no test file)"
        continue
    }

    Write-Host ""
    Write-Host "=== $probe ==="
    cargo test --manifest-path $manifest -p oncraft-wgpu-renderer `
        --test $probe -- --ignored --nocapture --test-threads=1
    if ($LASTEXITCODE -ne 0) {
        $failed += $probe
    }
}

Write-Host ""
if ($failed.Count -gt 0) {
    Write-Error ("Failed probes: " + ($failed -join ", "))
}

Write-Host "All GPU probes passed."
