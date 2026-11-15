"""Host-safe checks for the Windows Sandbox/WARP acceptance contract."""
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]


def main() -> None:
    launch_script = ROOT / "sandbox" / "launch-sandbox.ps1"
    launcher_source = launch_script.read_text(encoding="utf-8")
    assert "[switch]$PrepareOnly" in launcher_source
    completed = subprocess.run(
        [
            "powershell.exe",
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            str(launch_script),
            "-PrepareOnly",
        ],
        cwd=ROOT,
        capture_output=True,
        text=True,
        check=False,
    )
    assert completed.returncode == 0, completed.stdout + completed.stderr

    config_path = ROOT / "sandbox" / "results" / "oncraft-warp.current.wsb"
    root = ET.parse(config_path).getroot()
    assert root.findtext("VGpu") == "Disable"
    assert root.findtext("Networking") == "Disable"
    assert root.findtext("ClipboardRedirection") == "Disable"
    mappings = root.findall("./MappedFolders/MappedFolder")
    source = next(item for item in mappings if item.findtext("SandboxFolder") == r"C:\oncraft-src")
    results = next(item for item in mappings if item.findtext("SandboxFolder") == r"C:\oncraft-results")
    python = next(item for item in mappings if item.findtext("SandboxFolder") == r"C:\python313")
    jdk = next(item for item in mappings if item.findtext("SandboxFolder") == r"C:\jdk21")
    assert source.findtext("ReadOnly") == "true"
    assert results.findtext("ReadOnly") == "false"
    assert python.findtext("ReadOnly") == "true"
    assert jdk.findtext("ReadOnly") == "true"
    assert source.findtext("HostFolder") == str(ROOT)
    assert results.findtext("HostFolder") == str(ROOT / "sandbox" / "results")
    assert python.findtext("HostFolder", "").endswith(r"Programs\Python\Python313")
    assert jdk.findtext("HostFolder", "").endswith(r".jdks\ms-21.0.12.1")

    renderer = (ROOT / "render-dx12" / "src" / "dx" / "Renderer.cpp").read_text(encoding="utf-8")
    assert "EnumWarpAdapter" in renderer
    assert "D3D12CreateDevice(warpAdapter.Get()" in renderer
    main_source = (ROOT / "render-dx12" / "src" / "main.cpp").read_text(encoding="utf-8")
    assert 'wcscmp(argv[index], L"--adapter")' in main_source
    assert 'value == L"warp"' in main_source

    launcher = (ROOT / "sandbox" / "run-inside.ps1").read_text(encoding="utf-8")
    assert 'WDAGUtilityAccount' in launcher
    assert "ONCRAFT_FORCE_WARP" in launcher
    assert "ONCRAFT_SANDBOX_CONFIRMED" in launcher
    acceptance = (ROOT / "render-dx12" / "tests" / "planet_meshlet_hiz_lod_stress.py").read_text(encoding="utf-8")
    assert "require_isolated_warp()" in acceptance
    assert '"--adapter", "warp"' in acceptance
    meshlet_acceptance = (ROOT / "render-dx12" / "tests" / "planet_meshlet_stress.py").read_text(encoding="utf-8")
    assert "require_isolated_warp()" in meshlet_acceptance
    assert '"--adapter", "warp"' in meshlet_acceptance
    assert 'occlusion["mesh_shaders"] is True' in meshlet_acceptance
    assert 'occlusion["indirect_commands"] == 2' in meshlet_acceptance

    rust_launcher = ROOT / "sandbox" / "launch-rust-sandbox.ps1"
    rust_launcher_source = rust_launcher.read_text(encoding="utf-8")
    assert "[switch]$PrepareOnly" in rust_launcher_source
    rust_completed = subprocess.run(
        [
            "powershell.exe",
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            str(rust_launcher),
            "-PrepareOnly",
        ],
        cwd=ROOT,
        capture_output=True,
        text=True,
        check=False,
    )
    assert rust_completed.returncode == 0, rust_completed.stdout + rust_completed.stderr
    rust_config_path = ROOT / "sandbox" / "results" / "oncraft-rust-warp.current.wsb"
    rust_root = ET.parse(rust_config_path).getroot()
    assert rust_root.findtext("VGpu") == "Disable"
    assert rust_root.findtext("Networking") == "Disable"
    rust_mappings = rust_root.findall("./MappedFolders/MappedFolder")
    rust_source = next(item for item in rust_mappings if item.findtext("SandboxFolder") == r"C:\oncraft-src")
    rust_results = next(item for item in rust_mappings if item.findtext("SandboxFolder") == r"C:\oncraft-results")
    assert rust_source.findtext("ReadOnly") == "true"
    assert rust_results.findtext("ReadOnly") == "false"
    assert rust_source.findtext("HostFolder") == str(ROOT)
    assert rust_results.findtext("HostFolder") == str(ROOT / "sandbox" / "results")
    assert "run-rust-inside.ps1" in rust_root.findtext("LogonCommand/Command")

    rust_inside = (ROOT / "sandbox" / "run-rust-inside.ps1").read_text(encoding="utf-8")
    assert "WDAGUtilityAccount" in rust_inside
    assert "ONCRAFT_FORCE_WARP" in rust_inside
    assert "--backend" in rust_inside and "dx12" in rust_inside
    assert "--adapter" in rust_inside and "warp" in rust_inside
    assert "--demo" in rust_inside
    native_cli = (ROOT / "render-client-rs" / "crates" / "native" / "src" / "cli.rs").read_text(encoding="utf-8")
    assert '"--adapter"' in native_cli
    assert "AdapterPreference::Warp" in native_cli
    print("sandbox_contract_tests: PASS")


if __name__ == "__main__":
    main()
