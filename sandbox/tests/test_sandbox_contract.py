"""Host-safe checks for the Windows Sandbox/WARP acceptance contract."""
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]


def main() -> None:
    config_path = ROOT / "sandbox" / "oncraft-warp.wsb"
    root = ET.parse(config_path).getroot()
    assert root.findtext("VGpu") == "Disable"
    assert root.findtext("Networking") == "Disable"
    assert root.findtext("ClipboardRedirection") == "Disable"
    mappings = root.findall("./MappedFolders/MappedFolder")
    source = next(item for item in mappings if item.findtext("SandboxFolder") == r"C:\oncraft-src")
    results = next(item for item in mappings if item.findtext("SandboxFolder") == r"C:\oncraft-results")
    assert source.findtext("ReadOnly") == "true"
    assert results.findtext("ReadOnly") == "false"
    assert "oncraft-rescue" in source.findtext("HostFolder")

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
    print("sandbox_contract_tests: PASS")


if __name__ == "__main__":
    main()
