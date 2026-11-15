"""Capture synthetic dialogue/activity screens and require native modal layers."""
import ctypes
import os
from pathlib import Path
import subprocess
import time

from window_capture import capture_window, close_window, wait_window

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
REPORT = BUILD / "render-interaction.txt"
user32 = ctypes.WinDLL("user32", use_last_error=True)

for scene in ("dialogue", "dialogue-narrow", "activities", "activities-light"):
    REPORT.unlink(missing_ok=True)
    base_scene = "activities" if scene.startswith("activities") else "dialogue"
    arguments = [str(EXE), "--demo-scene", base_scene]
    if os.environ.get("ONCRAFT_FORCE_WARP") == "1":
        arguments += ["--adapter", "warp"]
    if scene == "activities-light":
        arguments.append("--light-theme")
    process = subprocess.Popen(arguments, cwd=ROOT)
    hwnd = None
    try:
        hwnd = wait_window(process)
        if scene == "dialogue-narrow":
            if not user32.SetWindowPos(hwnd, None, 40, 40, 640, 720, 0x0040):
                raise ctypes.WinError(ctypes.get_last_error())
            time.sleep(0.4)
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline and not REPORT.exists():
            if process.poll() is not None:
                raise AssertionError(f"{scene} client exited: {process.returncode}")
            time.sleep(0.05)
        report = REPORT.read_text(encoding="utf-8") if REPORT.exists() else ""
        if "INTERACTION OK" not in report:
            raise AssertionError(f"native {scene} interaction unavailable: {report!r}")
        if base_scene == "dialogue" and "choices=3" not in report:
            raise AssertionError(f"dialogue choices unavailable: {report}")
        if base_scene == "activities" and ("activities=2" not in report or "navigation=1" not in report):
            raise AssertionError(f"activity list/navigation unavailable: {report}")
        image = capture_window(hwnd)
        output = BUILD / f"interaction-{scene}.png"
        image.save(output, optimize=True)
        pixels = list(image.get_flattened_data())
        bright_text = sum(1 for red, green, blue in pixels if min(red, green, blue) > 150)
        print(f"capture_interactions: {scene} bright_text={bright_text} {output}")
        if bright_text < 500:
            raise AssertionError(f"{scene} modal text/panel is blank")
        if scene != "activities-light":
            red, green, blue = image.getpixel((40, 140))[:3]
            if blue <= red:
                raise AssertionError(f"dark palette has swapped color channels: {(red, green, blue)}")
    finally:
        close_window(process, hwnd)

print("capture_interactions: PASS")
