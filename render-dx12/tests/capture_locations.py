"""Capture synthetic planet and facility modes and require the native overlay."""
from pathlib import Path
import subprocess
import time

from window_capture import capture_window, close_window, wait_window

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
FEATURES = BUILD / "render-features.txt"

images = {}
for kind in ("planet", "facility"):
    FEATURES.unlink(missing_ok=True)
    process = subprocess.Popen([str(EXE), "--demo-scene", kind], cwd=ROOT)
    hwnd = None
    try:
        hwnd = wait_window(process)
        time.sleep(1)
        feature_text = FEATURES.read_text(encoding="utf-8") if FEATURES.exists() else ""
        if "OVERLAY OK" not in feature_text:
            raise AssertionError(f"native overlay unavailable: {feature_text}")
        image = capture_window(hwnd)
        output = BUILD / f"location-{kind}.png"
        image.save(output, optimize=True)
        bright = sum(
            1 for red, green, blue in image.get_flattened_data()
            if max(red, green, blue) > 40 and max(red, green, blue) - min(red, green, blue) > 15
        )
        print(f"capture_locations: {kind} bright={bright} {output}")
        minimum_bright = 500 if kind == "planet" else 100
        if bright < minimum_bright:
            raise AssertionError(f"{kind} scene/overlay is blank: {bright}")
        images[kind] = image
    finally:
        close_window(process, hwnd)

if images["planet"].tobytes() == images["facility"].tobytes():
    raise AssertionError("planet and facility scenes are identical")
print("capture_locations: PASS")
