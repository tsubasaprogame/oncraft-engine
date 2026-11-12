import json
import re
import subprocess
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[2]
executable = root / "render-dx12" / "build" / "Debug" / "oncraft-render-dx12.exe"
build = root / "render-dx12" / "build"


def run(width, height, label):
    output = build / f"occlusion-{label}.json"
    output.unlink(missing_ok=True)
    result = subprocess.run(
        [
            str(executable), "--demo-scene", "occlusion", "--frames", "90",
            "--width", str(width), "--height", str(height),
            "--pipeline", "gpu", "--gpu-occlusion", "on",
            "--benchmark-output", str(output), "--no-audio",
        ],
        cwd=root,
        timeout=90,
        check=False,
    )
    if result.returncode != 0:
        raise AssertionError(f"occlusion renderer exited with {result.returncode}")
    data = json.loads(output.read_text(encoding="utf-8"))
    text = (build / "render-smoke.txt").read_text(encoding="utf-8")
    if "HIZ" not in text or "synchronous_readback=0" not in text:
        raise AssertionError(f"missing Hi-Z diagnostics: {text}")
    if data.get("candidates") != 4 or data.get("drawn_instances") != 3:
        raise AssertionError(f"hidden/partial/foreground visibility mismatch: {data}")
    if data.get("occlusion_culled") != 1 or data.get("overflow") != 0:
        raise AssertionError(f"conservative occlusion mismatch: {data}")
    return data


def disocclusion():
    output = build / "occlusion-disocclusion.json"
    output.unlink(missing_ok=True)
    result = subprocess.run(
        [
            str(executable), "--demo-scene", "disocclusion", "--frames", "90",
            "--width", "1280", "--height", "720",
            "--pipeline", "gpu", "--gpu-occlusion", "on",
            "--benchmark-output", str(output), "--no-audio",
        ],
        cwd=root,
        timeout=90,
        check=False,
    )
    if result.returncode != 0:
        raise AssertionError(f"disocclusion renderer exited with {result.returncode}")
    data = json.loads(output.read_text(encoding="utf-8"))
    if data.get("peak_late_restored", 0) < 1:
        raise AssertionError(f"late pass did not restore disoccluded objects: {data}")
    if data.get("drawn_instances") != 4:
        raise AssertionError(f"revealed object did not remain visible: {data}")
    return data


even = run(1280, 720, "1280x720")
odd = run(1279, 719, "1279x719")
restored = disocclusion()
print(f"gpu_occlusion_stress: PASS: even={even} odd={odd} disocclusion={restored}")
