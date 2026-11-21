import json
import re
import subprocess
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[2]
report = root / "render-dx12" / "build" / "render-smoke.txt"
features = root / "render-dx12" / "build" / "render-features.txt"
executable = root / "render-dx12" / "build" / "Debug" / "oncraft-render-dx12.exe"


def run(extra):
    report.unlink(missing_ok=True)
    result = subprocess.run(
        [str(executable), *extra],
        cwd=root,
        timeout=60,
        check=False,
    )
    if result.returncode != 0:
        print(f"render_smoke: FAIL: exit code {result.returncode}")
        sys.exit(1)
    if not report.exists():
        print("render_smoke: FAIL: render-smoke.txt was not created")
        sys.exit(1)
    return report.read_text(encoding="utf-8")


text = run(["--demo", "--frames", "60"])
if not text.startswith("RENDER OK") or "instances=4" not in text:
    print(f"render_smoke: FAIL: {text}")
    sys.exit(1)
lines = text.strip().splitlines()
if len(lines) < 2 or not lines[1].startswith("FRAME TIME avg_ms=") or " p95_ms=" not in lines[1]:
    print(f"render_smoke: FAIL: missing frame metrics: {text}")
    sys.exit(1)
stress_text = run([
    "--demo-scene", "stress", "--stress-count", "2000", "--frames", "60",
    "--pipeline", "legacy", "--no-audio",
])
if ("instances=2000" not in stress_text or "candidates=2000" not in stress_text
        or "draws=2" not in stress_text or "triangles=0" in stress_text
        or "triangles=" not in stress_text
        or "PIPELINE mode=LEGACY reason=requested" not in stress_text):
    print(f"render_smoke: FAIL: invalid legacy stress metrics: {stress_text}")
    sys.exit(1)
benchmark = root / "render-dx12" / "build" / "gpu-visibility-smoke.json"
benchmark.unlink(missing_ok=True)
gpu_text = run([
    "--demo-scene", "stress", "--stress-count", "2000", "--frames", "60",
    "--pipeline", "gpu", "--gpu-occlusion", "off", "--benchmark-output", str(benchmark),
    "--no-audio",
])
gpu_instances = re.search(r"instances=(\d+)", gpu_text)
gpu_commands = re.search(r"indirect_commands=(\d+)", gpu_text)
if ("PIPELINE mode=GPU indirect=INDEXED compute=1" not in gpu_text
        or "candidates=2000" not in gpu_text or "overflow=0" not in gpu_text
        or "synchronous_readback=0" not in gpu_text or "triangles=0" in gpu_text
        or not gpu_instances or not 0 < int(gpu_instances.group(1)) <= 2000
        or not gpu_commands or int(gpu_commands.group(1)) == 0):
    print(f"render_smoke: FAIL: invalid GPU visibility metrics: {gpu_text}")
    sys.exit(1)
if not benchmark.exists():
    print("render_smoke: FAIL: --benchmark-output did not create JSON")
    sys.exit(1)
benchmark_data = json.loads(benchmark.read_text(encoding="utf-8"))
if benchmark_data.get("candidates") != 2000 or benchmark_data.get("pipeline") != "GPU":
    print(f"render_smoke: FAIL: invalid benchmark JSON: {benchmark_data}")
    sys.exit(1)
timing_fields = [
    "p99_ms", "cpu_prepare_ms", "cpu_submit_ms", "gpu_total_ms",
    "gpu_early_cull_ms", "gpu_early_draw_ms", "gpu_hiz_ms",
    "gpu_late_cull_ms", "gpu_late_draw_ms", "gpu_sky_ms",
]
if any(field not in benchmark_data for field in timing_fields):
    print(f"render_smoke: FAIL: missing timing fields: {benchmark_data}")
    sys.exit(1)
if benchmark_data["p99_ms"] <= 0 or benchmark_data["gpu_total_ms"] <= 0:
    print(f"render_smoke: FAIL: timing data was not collected: {benchmark_data}")
    sys.exit(1)
if benchmark_data.get("synchronous_readback") is not False:
    print(f"render_smoke: FAIL: synchronous timestamp readback: {benchmark_data}")
    sys.exit(1)

timed_benchmark = root / "render-dx12" / "build" / "gpu-timed-smoke.json"
timed_benchmark.unlink(missing_ok=True)
run([
    "--demo-scene", "stress", "--stress-count", "2000", "--frames", "60",
    "--pipeline", "gpu", "--gpu-occlusion", "on", "--warmup-seconds", "1",
    "--benchmark-seconds", "2", "--benchmark-output", str(timed_benchmark), "--no-audio",
])
timed_data = json.loads(timed_benchmark.read_text(encoding="utf-8"))
if (timed_data.get("frames", 0) <= 0
        or timed_data.get("total_frames", 0) < timed_data.get("frames", 0)
        or timed_data.get("warmup_seconds") != 1
        or timed_data.get("benchmark_seconds") != 2
        or timed_data.get("measured_seconds", 0) < 1.8
        or timed_data.get("average_fps", 0) <= 0
        or timed_data.get("vsync") is not False):
    print(f"render_smoke: FAIL: invalid timed benchmark: {timed_data}")
    sys.exit(1)
wall_frame_ms = 1000.0 / timed_data["average_fps"]
if abs(timed_data["average_frame_ms"] - wall_frame_ms) / wall_frame_ms > 0.05:
    print(f"render_smoke: FAIL: frame time excludes work outside Renderer: {timed_data}")
    sys.exit(1)
feature_text = features.read_text(encoding="utf-8") if features.exists() else ""
if "BACKGROUND OK mode=LAYERED textures=5 slices=12" not in feature_text:
    print(f"render_smoke: FAIL: default layered background unavailable: {feature_text}")
    sys.exit(1)
if "FRAME SCHEDULING slots=2 wait_after_present=0" not in feature_text:
    print(f"render_smoke: FAIL: per-present GPU wait still enabled: {feature_text}")
    sys.exit(1)
if "MESH STORAGE heap=DEFAULT" not in feature_text:
    print(f"render_smoke: FAIL: static meshes are not in default heaps: {feature_text}")
    sys.exit(1)

run(["--demo", "--frames", "2", "--sky-mode", "texture", "--no-audio"])
feature_text = features.read_text(encoding="utf-8") if features.exists() else ""
if "BACKGROUND OK mode=TEXTURE textures=3 slices=12" not in feature_text:
    print(f"render_smoke: FAIL: texture background unavailable: {feature_text}")
    sys.exit(1)

run(["--demo", "--frames", "2", "--sky-mode", "layered", "--no-audio"])
feature_text = features.read_text(encoding="utf-8") if features.exists() else ""
if "BACKGROUND OK mode=LAYERED textures=5 slices=12" not in feature_text:
    print(f"render_smoke: FAIL: layered background unavailable: {feature_text}")
    sys.exit(1)

disabled_text = run(["--demo", "--frames", "2", "--no-audio"])
if "AUDIO DISABLED" not in disabled_text:
    print(f"render_smoke: FAIL: --no-audio diagnostics unavailable: {disabled_text}")
    sys.exit(1)

legacy = subprocess.run(
    [str(executable), "--demo", "--frames", "2", "--sky-mode", "procedural", "--no-audio"],
    cwd=root,
    timeout=60,
    check=False,
)
if legacy.returncode != 2:
    print(f"render_smoke: FAIL: removed procedural mode returned {legacy.returncode}, expected 2")
    sys.exit(1)
print(f"render_smoke: PASS: {text.strip()} LAYERED TEXTURE LEGACY REJECTED AUDIO DISABLED")
