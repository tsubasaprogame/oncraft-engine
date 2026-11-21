"""Hardware acceptance for meshlet Hi-Z and GPU-selected planet LODs."""
from __future__ import annotations

import json
from pathlib import Path
import subprocess

from sandbox_guard import require_isolated_warp

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXECUTABLE = BUILD / "Debug" / "oncraft-render-dx12.exe"


def diagnostics() -> str:
    error = BUILD / "render-error.txt"
    return error.read_text(encoding="utf-8") if error.exists() else "no renderer diagnostics"


def run(label: str, *, scene: str = "planet", distance: float = 25.0,
        occlusion: str = "off", lod: str = "off", frames: int = 120) -> dict[str, object]:
    output = BUILD / f"planet-meshlet-hiz-lod-{label}.json"
    output.unlink(missing_ok=True)
    result = subprocess.run(
        [
            str(EXECUTABLE), "--demo-scene", scene, "--demo-tick", "30", "--no-audio",
            "--no-sky", "--pipeline", "gpu", "--mesh-shaders", "auto",
            "--adapter", "warp", "--gpu-occlusion", occlusion, "--gpu-lod", lod,
            "--camera-yaw", "0.6", "--camera-height-factor", "0.7",
            "--camera-distance", str(distance), "--width", "1280", "--height", "720",
            "--frames", str(frames), "--benchmark-output", str(output),
        ],
        cwd=ROOT, timeout=90, check=False,
    )
    if result.returncode != 0:
        raise AssertionError(f"{label} renderer exited with {result.returncode}: {diagnostics()}")
    if not output.exists():
        raise AssertionError(f"{label} benchmark was not written")
    return json.loads(output.read_text(encoding="utf-8"))


def assert_active(data: dict[str, object], passes: int) -> None:
    assert data["mesh_shaders"] is True, data
    assert data["meshlet_fallback_reason"] == "", data
    assert data["indirect_commands"] == passes, data
    assert data["draw_submissions"] == passes, data
    assert data["synchronous_readback"] is False, data
    assert 0 < data["meshlet_readback_age"] <= 2, data
    assert data["meshlet_readback_failures"] == 0, data
    assert data["meshlet_counter_failures"] == 0, data
    assert data["drawn_triangles"] == data["meshlet_triangles"], data
    represented = data["lod0_instances"] + data["lod1_instances"] + data["impostor_instances"]
    assert represented == data["drawn_instances"], data


def main() -> None:
    require_isolated_warp()
    occlusion = run("occlusion", occlusion="on")
    assert_active(occlusion, 2)
    assert occlusion["meshlets_tested"] == 1064, occlusion
    assert occlusion["meshlet_representation"] == 0, occlusion

    endpoints = {}
    for label, distance, representation in (("near", 25.0, 0), ("medium", 120.0, 1), ("far", 250.0, 2)):
        data = run(label, lod="on", distance=distance)
        assert_active(data, 1)
        assert data["meshlet_representation"] == representation, data
        assert data["drawn_instances"] == 1, data
        endpoints[label] = data
    assert endpoints["far"]["meshlet_triangles"] == 2, endpoints["far"]
    assert endpoints["medium"]["meshlet_triangles"] < endpoints["near"]["meshlet_triangles"], endpoints

    motion = run("motion", scene="planet-motion", occlusion="on", lod="on", frames=240)
    assert_active(motion, 2)
    assert motion["lod_representation_mask"] == 7, motion
    assert motion["lod_invariant_failures"] == 0, motion
    assert motion["lod_readback_failures"] == 0, motion
    assert motion["peak_meshlet_late_restored"] > 0, motion

    report = {
        "status": "PASS",
        "occlusion": occlusion,
        "endpoints": endpoints,
        "motion": motion,
    }
    path = BUILD / "planet-meshlet-hiz-lod-report.json"
    path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"planet_meshlet_hiz_lod_stress: PASS: {json.dumps(report)}")


if __name__ == "__main__":
    main()
