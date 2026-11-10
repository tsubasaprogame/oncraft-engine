"""Capture the synthetic combat scene and require all native combat layers."""
from pathlib import Path
import subprocess
import time

from window_capture import capture_window, close_window, wait_window

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
REPORT = BUILD / "render-combat.txt"
IMAGE = BUILD / "combat.png"

REPORT.unlink(missing_ok=True)
process = subprocess.Popen([str(EXE), "--demo-scene", "combat"], cwd=ROOT)
hwnd = None
try:
    hwnd = wait_window(process)
    deadline = time.monotonic() + 10
    while time.monotonic() < deadline and not REPORT.exists():
        if process.poll() is not None:
            raise AssertionError(f"combat client exited: {process.returncode}")
        time.sleep(0.05)
    report = REPORT.read_text(encoding="utf-8") if REPORT.exists() else ""
    required = (
        "COMBAT OK", "ships=3", "slots=2", "pips=2", "markers=2",
        "rings=2", "beams=2", "destructions=1", "AUDIO OK",
    )
    missing = [token for token in required if token not in report]
    if missing or "one_shots=0" in report:
        raise AssertionError(f"combat layers/audio voices unavailable: {missing}; {report}")
    image = capture_window(hwnd)
    image.save(IMAGE, optimize=True)
    pixels = list(image.get_flattened_data())
    green = sum(1 for red, green, blue in pixels if green > 150 and green > red * 1.4 and green > blue * 1.2)
    gold = sum(1 for red, green, blue in pixels if red > 150 and green > 100 and blue < 100)
    print(f"capture_combat: green={green} gold={gold} {IMAGE}")
    if green < 100 or gold < 50:
        raise AssertionError("combat HUD/target colors are not visible")
    print("capture_combat: PASS")
finally:
    close_window(process, hwnd)
