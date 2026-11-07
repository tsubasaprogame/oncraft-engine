import subprocess
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[2]
report = root / "render-dx12" / "build" / "render-smoke.txt"
report.unlink(missing_ok=True)
executable = root / "render-dx12" / "build" / "Debug" / "oncraft-render-dx12.exe"
result = subprocess.run(
    [str(executable), "--demo", "--frames", "60"],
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
text = report.read_text(encoding="utf-8")
if not text.startswith("RENDER OK") or "instances=4" not in text:
    print(f"render_smoke: FAIL: {text}")
    sys.exit(1)
lines = text.strip().splitlines()
if len(lines) < 2 or not lines[1].startswith("FRAME TIME avg_ms=") or " p95_ms=" not in lines[1]:
    print(f"render_smoke: FAIL: missing frame metrics: {text}")
    sys.exit(1)
features = root / "render-dx12" / "build" / "render-features.txt"
feature_text = features.read_text(encoding="utf-8") if features.exists() else ""
if "SKY OK textures=3" not in feature_text or "STARS OK count=49454" not in feature_text:
    print(f"render_smoke: FAIL: sky/star features unavailable: {feature_text}")
    sys.exit(1)
report.unlink(missing_ok=True)
disabled = subprocess.run(
    [str(executable), "--demo", "--frames", "2", "--no-audio"],
    cwd=root,
    timeout=60,
    check=False,
)
disabled_text = report.read_text(encoding="utf-8") if report.exists() else ""
if disabled.returncode != 0 or "AUDIO DISABLED" not in disabled_text:
    print(f"render_smoke: FAIL: --no-audio diagnostics unavailable: {disabled_text}")
    sys.exit(1)
print(f"render_smoke: PASS: {text.strip()} AUDIO DISABLED")
