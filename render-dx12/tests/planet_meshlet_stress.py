"""Hardware acceptance for the exact 100K planet and DX12 mesh-shader path."""
from __future__ import annotations

import ctypes
from ctypes import wintypes
import json
import math
from pathlib import Path
import subprocess
import time

import numpy as np
from PIL import Image, ImageDraw, ImageStat

from sandbox_guard import require_isolated_warp
from window_capture import close_window, user32, wait_window

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXECUTABLE = BUILD / "Debug" / "oncraft-render-dx12.exe"
MAX_NORMALIZED_RGB_DIFFERENCE = 0.02


def diagnostics() -> str:
    error = BUILD / "render-error.txt"
    return error.read_text(encoding="utf-8") if error.exists() else "no renderer diagnostics"


def common_arguments(width: int = 1280, height: int = 720) -> list[str]:
    return [
        "--demo-scene", "planet", "--demo-tick", "30", "--no-audio", "--no-sky",
        "--adapter", "warp", "--gpu-occlusion", "off", "--gpu-lod", "off",
        "--camera-yaw", "0.6", "--camera-height-factor", "0.7", "--camera-distance", "25",
        "--width", str(width), "--height", str(height),
    ]


def run_benchmark(
    label: str,
    pipeline: str,
    mesh_shaders: str,
    extra: list[str] | None = None,
    frames: int = 120,
) -> dict[str, object]:
    output = BUILD / f"planet-meshlet-{label}.json"
    output.unlink(missing_ok=True)
    command = [
        str(EXECUTABLE), *common_arguments(), "--pipeline", pipeline,
        "--mesh-shaders", mesh_shaders, "--frames", str(frames),
        "--benchmark-output", str(output), *(extra or []),
    ]
    result = subprocess.run(command, cwd=ROOT, timeout=90, check=False)
    if result.returncode != 0:
        raise AssertionError(f"{label} renderer exited with {result.returncode}: {diagnostics()}")
    if not output.exists():
        raise AssertionError(f"{label} benchmark was not written")
    return json.loads(output.read_text(encoding="utf-8"))


def assert_mesh_invariants(data: dict[str, object], label: str) -> None:
    for key in (
        "mesh_shaders", "meshlets_tested", "meshlets_drawn", "meshlet_triangles",
        "meshlet_fallback_reason", "meshlet_readback_age", "meshlet_readback_failures",
        "meshlet_counter_failures",
    ):
        assert key in data, (label, key, data)
    assert data["mesh_shaders"] is True, (label, data)
    assert data["meshlets_tested"] == 1064, (label, data)
    assert data["meshlet_fallback_reason"] == "", (label, data)
    assert 0 < data["meshlet_readback_age"] <= 2, (label, data)
    assert data["meshlet_readback_failures"] == 0, (label, data)
    assert data["meshlet_counter_failures"] == 0, (label, data)
    assert data["drawn_triangles"] == data["meshlet_triangles"], (label, data)
    assert data["meshlet_triangles"] <= data["meshlets_drawn"] * 124, (label, data)
    assert (data["meshlets_drawn"] > 0) == (data["meshlet_triangles"] > 0), (label, data)
    assert data["synchronous_readback"] is False, (label, data)
    assert data["draw_submissions"] == 1 and data["indirect_commands"] == 1, (label, data)
    for key in ("average_fps", "average_frame_ms", "gpu_total_ms"):
        assert math.isfinite(data[key]), (label, key, data[key])


def capture(label: str, mesh_shaders: str) -> Image.Image:
    output = BUILD / f"planet-{label}-1080.png"
    process = subprocess.Popen(
        [
            str(EXECUTABLE), *common_arguments(1920, 1080), "--pipeline", "gpu",
            "--mesh-shaders", mesh_shaders, "--borderless",
        ],
        cwd=ROOT,
    )
    hwnd = None
    try:
        hwnd = wait_window(process, timeout=45)
        user32.SetWindowPos.argtypes = [
            wintypes.HWND, wintypes.HWND, ctypes.c_int, ctypes.c_int,
            ctypes.c_int, ctypes.c_int, wintypes.UINT,
        ]
        user32.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
        user32.SetWindowPos(hwnd, None, 0, 0, 1920, 1080, 0x0020)
        user32.SetForegroundWindow(hwnd)
        time.sleep(2)
        client = wintypes.RECT()
        user32.GetClientRect(hwnd, ctypes.byref(client))
        if (client.right, client.bottom) != (1920, 1080):
            raise AssertionError(
                f"unexpected {label} client size: {(client.right, client.bottom)}")
        # PrintWindow returns a white bitmap for this popup swap chain; capture
        # the foreground popup from the desktop instead.
        from PIL import ImageGrab
        image = ImageGrab.grab(bbox=(0, 0, 1920, 1080), all_screens=True).convert("RGB")
        image.save(output, optimize=True)
        scene_stats = ImageStat.Stat(image.crop((0, 0, 1920, 1000)).convert("L"))
        if scene_stats.stddev[0] <= 2 or scene_stats.mean[0] >= 200:
            raise AssertionError(
                f"blank or white {label} scene: mean={scene_stats.mean}, stddev={scene_stats.stddev}")
        return image
    finally:
        close_window(process, hwnd)


def main() -> None:
    require_isolated_warp()
    legacy = run_benchmark("legacy", "legacy", "off")
    assert legacy["drawn_triangles"] == 100000, legacy
    assert legacy["mesh_shaders"] is False and legacy["meshlet_fallback_reason"] == "disabled", legacy

    indexed = run_benchmark("indexed", "gpu", "off")
    assert indexed["drawn_triangles"] == 100000, indexed
    assert indexed["mesh_shaders"] is False and indexed["meshlet_fallback_reason"] == "disabled", indexed
    assert indexed["indirect_commands"] == 1 and indexed["synchronous_readback"] is False, indexed

    mesh = run_benchmark("smoke", "gpu", "auto")
    assert_mesh_invariants(mesh, "smoke")
    assert mesh["meshlets_drawn"] > 0 and mesh["meshlet_triangles"] > 0, mesh
    features = (BUILD / "render-features.txt").read_text(encoding="utf-8")
    assert "MESH SHADERS supported=1 ready=1 meshlets=1064 fallback=" in features, features

    occlusion = run_benchmark(
        "occlusion", "gpu", "auto", ["--gpu-occlusion", "on"])
    assert occlusion["mesh_shaders"] is True, occlusion
    assert occlusion["meshlet_fallback_reason"] == "", occlusion
    assert occlusion["indirect_commands"] == 2, occlusion
    assert occlusion["draw_submissions"] == 2, occlusion
    assert occlusion["drawn_triangles"] == occlusion["meshlet_triangles"], occlusion

    indexed_image = capture("indexed", "off")
    mesh_image = capture("mesh", "auto")
    first = np.asarray(indexed_image, dtype=np.int16)
    second = np.asarray(mesh_image, dtype=np.int16)
    difference = np.abs(first - second).mean(axis=(0, 1)) / 255.0
    assert float(difference.max()) <= MAX_NORMALIZED_RGB_DIFFERENCE, {
        "normalizedRgbDifference": difference.tolist(),
        "indexed": str(BUILD / "planet-indexed-1080.png"),
        "mesh": str(BUILD / "planet-mesh-1080.png"),
    }
    comparison = Image.new("RGB", (1920, 570), (5, 8, 14))
    comparison.paste(indexed_image.resize((960, 540), Image.Resampling.LANCZOS), (0, 30))
    comparison.paste(mesh_image.resize((960, 540), Image.Resampling.LANCZOS), (960, 30))
    draw = ImageDraw.Draw(comparison)
    draw.text((12, 8), "Indexed indirect | 100K source triangles", fill=(230, 235, 245))
    draw.text((972, 8), "Mesh shaders | 1064 meshlets", fill=(230, 235, 245))
    comparison_path = BUILD / "planet-meshlet-parity.png"
    comparison.save(comparison_path, optimize=True)

    motion: list[dict[str, object]] = []
    for index, (yaw, height, distance) in enumerate((
        (0.2, 0.45, 12.0), (1.4, 0.9, 25.0), (2.8, 1.2, 45.0), (4.1, 0.7, 18.0),
    )):
        data = run_benchmark(
            f"motion-{index}", "gpu", "auto",
            ["--camera-yaw", str(yaw), "--camera-height-factor", str(height),
             "--camera-distance", str(distance)],
        )
        assert_mesh_invariants(data, f"motion-{index}")
        assert data["meshlets_drawn"] > 0, data
        motion.append(data)

    outside = run_benchmark(
        "outside", "gpu", "auto", ["--camera-target-x", "10000"])
    assert_mesh_invariants(outside, "outside")
    assert outside["meshlets_drawn"] == 0 and outside["meshlet_triangles"] == 0, outside
    assert outside["drawn_instances"] == 0 and outside["drawn_triangles"] == 0, outside

    report = {
        "status": "PASS",
        "sourceTriangles": 100000,
        "meshlets": 1064,
        "staticNormalizedRgbDifference": difference.tolist(),
        "maximumNormalizedRgbDifference": MAX_NORMALIZED_RGB_DIFFERENCE,
        "comparison": str(comparison_path),
        "legacy": legacy,
        "indexed": indexed,
        "mesh": mesh,
        "motion": motion,
        "outsideFrustum": outside,
    }
    report_path = BUILD / "planet-meshlet-stress-report.json"
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(f"planet_meshlet_stress: PASS: {json.dumps({'mesh': mesh, 'outside': outside, 'rgbDifference': difference.tolist()})}")


if __name__ == "__main__":
    main()
