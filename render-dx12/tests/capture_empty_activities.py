"""Capture the empty activities state and require real, non-black content.

The scene has a valid facility/dialogue payload with `activities=[]`. The
client must draw an explicit empty state, not a stale activity and not a
demo substitution. Runs on the WARP adapter inside Windows Sandbox; the host
must not create a D3D12 device.
"""
import os
from pathlib import Path
import subprocess
import time

from window_capture import capture_window, close_window, wait_window

ROOT = Path(__file__).resolve().parents[2]
BUILD = ROOT / "render-dx12" / "build"
EXE = BUILD / "Debug" / "oncraft-render-dx12.exe"
REPORT = BUILD / "render-interaction.txt"
ERROR_REPORT = BUILD / "render-error.txt"
IMAGE = BUILD / "empty-activities.png"
STATS = BUILD / "empty-activities.txt"
CLIENT_LOG = BUILD / "empty-activities-client.log"

REPORT.unlink(missing_ok=True)
ERROR_REPORT.unlink(missing_ok=True)
arguments = [str(EXE), "--demo-scene", "activities-empty"]
if os.environ.get("ONCRAFT_FORCE_WARP") == "1":
    arguments += ["--adapter", "warp"]

client_log = CLIENT_LOG.open("wb")
process = subprocess.Popen(arguments, cwd=ROOT, stdout=client_log, stderr=subprocess.STDOUT)
hwnd = None


def client_output() -> str:
    client_log.flush()
    try:
        return CLIENT_LOG.read_text(encoding="utf-8", errors="replace")[-2000:]
    except OSError:
        return ""


try:
    hwnd = wait_window(process, timeout=120)
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline and not REPORT.exists():
        if ERROR_REPORT.exists():
            raise AssertionError(
                f"empty-activities client failed: {ERROR_REPORT.read_text(encoding='utf-8')}"
            )
        if process.poll() is not None:
            raise AssertionError(
                f"empty-activities client exited: {process.returncode}\n{client_output()}"
            )
        time.sleep(0.05)
    report = REPORT.read_text(encoding="utf-8") if REPORT.exists() else ""
    if "INTERACTION OK" not in report:
        raise AssertionError(
            f"empty activities state was not presented: {report!r}\n{client_output()}"
        )
    if "activities=0" not in report:
        raise AssertionError(f"scene did not have real empty activities: {report}")
    if "choices=0" not in report:
        raise AssertionError(f"empty activities must not offer choices: {report}")
    if "navigation=1" in report:
        raise AssertionError(f"empty activities must not navigate: {report}")

    image = capture_window(hwnd)
    image.save(IMAGE, optimize=True)
    pixels = list(image.get_flattened_data())
    width, height = image.size
    bright_text = sum(1 for red, green, blue in pixels if min(red, green, blue) > 150)
    non_black = sum(1 for red, green, blue in pixels if max(red, green, blue) > 20)
    total = max(1, width * height)
    stats = (
        f"scene=activities-empty width={width} height={height} "
        f"bright_text={bright_text} non_black={non_black} "
        f"non_black_ratio={non_black / total:.4f} {report.strip()}"
    )
    STATS.write_text(stats + "\n", encoding="utf-8")
    print(f"capture_empty_activities: {stats}")
    if bright_text < 500:
        raise AssertionError("empty-state title/body is blank")
    if non_black / total < 0.25:
        raise AssertionError("empty-state frame is almost black")
finally:
    close_window(process, hwnd)
    client_log.close()

print("capture_empty_activities: PASS")
