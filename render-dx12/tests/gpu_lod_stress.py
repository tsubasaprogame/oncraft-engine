import json
import subprocess
from pathlib import Path

root = Path(__file__).resolve().parents[2]
executable = root / "render-dx12" / "build" / "Debug" / "oncraft-render-dx12.exe"
build = root / "render-dx12" / "build"


def run(lod_enabled):
    label = "on" if lod_enabled else "off"
    output = build / f"lod-stress-{label}.json"
    output.unlink(missing_ok=True)
    result = subprocess.run(
        [
            str(executable), "--demo-scene", "stress", "--stress-count", "2000",
            "--frames", "120", "--width", "1920", "--height", "1080",
            "--pipeline", "gpu", "--gpu-occlusion", "on", "--gpu-lod", label,
            "--benchmark-output", str(output), "--no-audio",
        ],
        cwd=root,
        timeout=90,
        check=False,
    )
    if result.returncode != 0:
        error = build / "render-error.txt"
        details = error.read_text(encoding="utf-8") if error.exists() else "no renderer diagnostics"
        raise AssertionError(f"LOD renderer exited with {result.returncode}: {details}")
    data = json.loads(output.read_text(encoding="utf-8"))
    counters = [data.get(name) for name in ("lod0_instances", "lod1_instances", "impostor_instances")]
    if any(value is None for value in counters):
        raise AssertionError(f"missing representation counters: {data}")
    if data.get("gpu_lod") is not lod_enabled:
        raise AssertionError(f"wrong LOD mode: {data}")
    if sum(counters) != data.get("drawn_instances"):
        raise AssertionError(f"representation counts do not match visible instances: {data}")
    if data.get("overflow") != 0 or data.get("synchronous_readback") is not False:
        raise AssertionError(f"visibility budget/readback mismatch: {data}")
    if lod_enabled:
        if data["impostor_instances"] < 1:
            raise AssertionError(f"distant objects did not select impostors: {data}")
        if data["drawn_triangles"] >= 606000:
            raise AssertionError(f"LOD did not reduce triangle work: {data}")
    elif data["lod1_instances"] != 0 or data["impostor_instances"] != 0:
        raise AssertionError(f"LOD-off scene used reduced representations: {data}")
    return data


lod_off = run(False)
lod_on = run(True)
print(f"gpu_lod_stress: PASS: off={lod_off} on={lod_on}")
